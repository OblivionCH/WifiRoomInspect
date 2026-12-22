package com.fieldops.wifiinspect.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.fieldops.wifiinspect.data.FloorPicker
import com.fieldops.wifiinspect.data.RoomGroups
import com.fieldops.wifiinspect.data.RoomInfo
import com.fieldops.wifiinspect.data.SchoolPresetRules
import com.fieldops.wifiinspect.data.SchoolPresets
import com.fieldops.wifiinspect.data.SsidBackup
import com.fieldops.wifiinspect.data.SsidImport
import com.fieldops.wifiinspect.data.SsidRules
import com.fieldops.wifiinspect.data.SsidTable
import com.fieldops.wifiinspect.data.SsidTemplate
import java.io.ByteArrayOutputStream
import java.io.InputStream

/**
 * 「WiFi 对应表」弹窗（1.15.0）：班级级 SSID / 楼层分组的批量维护入口。
 *
 * 为什么要有它：SSID 往往得走到教室连上才拿得到，但学校手里其实有一张「教室 ↔ SSID」
 * 的对应表。分两页：
 * - **逐班编辑**：一行一个班，两个框直接改 SSID 和楼层分组；改错、连错、没连到过的都能改
 * - **粘贴导入**：把表从 Excel 复制出来（班号 SSID [楼层分组]）直接粘贴，先预览匹配结果再应用
 *
 * 两个页签都是「改草稿 → 保存/应用」才落盘；点关闭/取消什么都不写。
 *
 * 1.21.0：底部「导出备份」把**已保存**的 WiFi 对应值导出一份 CSV（含分组列），
 * 同一个弹窗的「从文件导入」选回来就能还原。
 *
 * 1.22.0：逐班编辑里每个班的分组右上方带 ×，点一下直接清掉该班的分组；顶部多了
 * 「批量填入分组」入口（选楼栋 → 在班级网格里点 / 滑动多选未分组的班 → 一次写入）。
 *
 * 1.36.0：逐班编辑每行标「自动 / 手动」—— 没手填的班按预设自动推导（[SsidAuto]），
 * 改过就锁定为手动，清空回自动；导出备份用**生效 SSID**（含自动值）。
 */
@Composable
internal fun SsidMapDialog(
    classes: List<RoomInfo>,
    ssidMap: Map<String, String>,
    /** 自动推导的 SSID（1.36.0）：没手动填的班实时算出来只读展示，手动值优先。 */
    autoSsidMap: Map<String, String> = emptyMap(),
    groupMap: Map<String, String>,
    /** 学校级预设（1.22.0 起整份传进来：取前缀预设 + 批量填入时选楼栋 / 楼层）。 */
    presets: SchoolPresets = SchoolPresets(),
    /** 导出备份文件名里用的学校名（1.21.0）。 */
    schoolName: String = "",
    /** 打开独立的「批量填入楼层分组」页（1.22.0）；null = 不提供入口。 */
    onOpenBatchFill: (() -> Unit)? = null,
    onApply: (RoomMetaPatch, String?) -> Unit,
    onDismiss: () -> Unit
) {
    val prefixes = presets.ssidPrefixes
    var tab by remember { mutableStateOf(0) }
    val context = LocalContext.current
    // 1.36.0：生效 SSID = 自动推导值打底 + 手动值覆盖（计数和导出都按生效的来）
    val effectiveSsids = remember(autoSsidMap, ssidMap) { autoSsidMap + ssidMap }
    val savedCount = remember(classes, effectiveSsids) {
        classes.count { !effectiveSsids[it.id].isNullOrBlank() }
    }
    // 1.21.0：导出已保存的 WiFi 对应值（CSV，UTF-8 带 BOM，Excel / WPS 打开不乱码）。
    // 导的是已落盘的生效 SSID（含自动推导）/ groupMap，不是逐班编辑里还没点「保存修改」的草稿。
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val ok = runCatching {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(SsidBackup.toBytes(classes, effectiveSsids, groupMap))
            } ?: error("写不了这个位置")
        }.isSuccess
        val message = if (ok) {
            "已导出 $savedCount 个班的 WiFi 对应值"
        } else {
            "导出失败：写不了这个位置，换个文件夹再试"
        }
        Toast.makeText(context, message, if (ok) Toast.LENGTH_SHORT else Toast.LENGTH_LONG).show()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        title = { Text("WiFi 对应表") },
        text = {
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TabChip("逐班编辑", selected = tab == 0, onClick = { tab = 0 })
                    TabChip("粘贴导入", selected = tab == 1, onClick = { tab = 1 })
                }
                Spacer(Modifier.height(8.dp))
                if (tab == 0) {
                    EditTable(
                        classes = classes,
                        ssidMap = ssidMap,
                        autoSsidMap = autoSsidMap,
                        groupMap = groupMap,
                        presets = presets,
                        onOpenBatchFill = onOpenBatchFill,
                        onApply = onApply,
                        onDismiss = onDismiss
                    )
                } else {
                    PasteTable(classes, onApply, onDismiss)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (savedCount == 0) {
                        Toast.makeText(
                            context,
                            "还没有保存过任何班的 WiFi，没有可导出的",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        exportLauncher.launch(SsidBackup.suggestedFileName(schoolName))
                    }
                }
            ) { Text("导出备份") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )
}

@Composable
private fun EditTable(
    classes: List<RoomInfo>,
    ssidMap: Map<String, String>,
    autoSsidMap: Map<String, String>,
    groupMap: Map<String, String>,
    presets: SchoolPresets,
    onOpenBatchFill: (() -> Unit)?,
    onApply: (RoomMetaPatch, String?) -> Unit,
    onDismiss: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val prefixes = presets.ssidPrefixes
    // 草稿只在打开弹窗（或班级清单变化）时按当前值初始化一次：
    // 1.22.0 起「分组 ×」会立刻调 onApply 清掉已保存的分组，不能因此把别的行还没保存的草稿冲掉
    // 1.36.0：初始值按**生效** SSID（手动 ?: 自动推导），自动值直接填在框里，改掉才算手动
    val ssidDraft = remember(classes) {
        mutableStateMapOf<String, String>().apply {
            classes.forEach { put(it.id, (ssidMap[it.id] ?: autoSsidMap[it.id]).orEmpty()) }
        }
    }
    val groupDraft = remember(classes) {
        mutableStateMapOf<String, String>().apply {
            classes.forEach { put(it.id, groupMap[it.id].orEmpty()) }
        }
    }
    var notice by remember { mutableStateOf<String?>(null) }
    // 前缀预设作用于「正在编辑的那一行」：记下最后获得焦点的 SSID 输入框属于哪个班
    var focusRoomId by remember { mutableStateOf<String?>(null) }

    Column {
        if (onOpenBatchFill != null) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onOpenBatchFill,
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
                ) {
                    Text("批量填入分组（选楼栋 → 滑选未分配的班）", fontSize = 12.sp)
                }
            }
        }
        Text(
            text = "每行最右列「楼层 / 分组」就是楼层信息录入处：点一下输入框打开选择" +
                "（先选楼栋 / 路线，再选这栋楼的楼层 / 房间号，也可在弹窗里直接手写）；" +
                "学校预设里还没设时照样能手写。已填分组时点右侧 × 一键清掉。" +
                "WiFi 名没手填时按预设自动给出（楼栋前缀-楼层-序号，标「自动」）；" +
                "改过就锁定为「手动」（以手动为准）；清空留白恢复自动。",
            fontSize = 10.sp,
            lineHeight = 14.sp,
            color = scheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 6.dp)
        )
        if (prefixes.isNotEmpty()) {
            PrefixChips(
                prefixes = prefixes,
                current = focusRoomId?.let { ssidDraft[it].orEmpty() }.orEmpty(),
                label = "SSID 前缀预设（先点某行 WiFi 输入框，再点前缀）",
                onPick = { prefix ->
                    val id = focusRoomId
                    if (id == null) {
                        notice = "先点一下要填的那一行 WiFi 输入框，再点前缀"
                    } else {
                        ssidDraft[id] = SchoolPresetRules.applyPrefix(
                            ssidDraft[id].orEmpty(),
                            prefix,
                            prefixes
                        )
                        notice = null
                    }
                }
            )
            Spacer(Modifier.height(8.dp))
        }
        Row(
            Modifier.fillMaxWidth().padding(bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "班级",
                fontSize = 10.sp,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.width(56.dp)
            )
            Text(
                "本班 WiFi（SSID）",
                fontSize = 10.sp,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(4.dp))
            Text(
                "楼层 / 分组（点选 · × 清）",
                fontSize = 10.sp,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.weight(1.05f)
            )
        }
        LazyColumn(
            Modifier.fillMaxWidth().heightIn(max = 280.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items(items = classes, key = { it.id }) { room ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val autoValue = autoSsidMap[room.id]
                    val draftSsid = SsidRules.normalize(ssidDraft[room.id].orEmpty())
                    // 1.36.0：改过（与自动值不同）→ 手动锁定；空着或等于自动值 → 自动
                    val ssidTag = when {
                        draftSsid.isNotEmpty() && draftSsid != autoValue -> "手动"
                        autoValue != null -> "自动"
                        else -> null
                    }
                    Column(Modifier.width(56.dp)) {
                        Text(
                            text = room.labelDisplay,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = room.grade,
                            fontSize = 9.sp,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                    InlineField(
                        value = ssidDraft[room.id].orEmpty(),
                        onValueChange = {
                            ssidDraft[room.id] = it
                            notice = null
                        },
                        onFocus = { focusRoomId = room.id },
                        placeholder = autoValue.orEmpty(),
                        tag = ssidTag,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(4.dp))
                    Row(
                        Modifier.weight(1.05f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        GroupField(
                            roomLabel = room.labelDisplay,
                            value = groupDraft[room.id].orEmpty(),
                            onValueChange = {
                                groupDraft[room.id] = it
                                notice = null
                            },
                            presets = presets,
                            modifier = Modifier.weight(1f)
                        )
                        val hasGroup = !groupDraft[room.id].isNullOrBlank()
                        if (hasGroup) {
                            // 1.22.0：分组右上角的 × —— 点一下清掉这个班的分组设定；
                            // 已经保存过的立刻落盘，只清草稿不用再点「保存修改」
                            Box(
                                Modifier
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .clickable {
                                        val hadSaved = !groupMap[room.id].isNullOrBlank()
                                        groupDraft[room.id] = ""
                                        notice = null
                                        if (hadSaved) {
                                            onApply(
                                                RoomMetaPatch(clearGroups = setOf(room.id)),
                                                "已清除「${room.fullName}」的楼层 / 路线分组"
                                            )
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "×",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = scheme.error
                                )
                            }
                        } else {
                            Spacer(Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
        notice?.let {
            Spacer(Modifier.height(6.dp))
            Text(it, color = scheme.error, style = MaterialTheme.typography.labelSmall)
        }
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = {
                val (patch, error) = diffMeta(
                    classes, ssidMap, autoSsidMap, groupMap, ssidDraft, groupDraft
                )
                when {
                    error != null -> notice = error
                    patch == null || patch.isEmpty -> notice = "没有改动"
                    else -> {
                        onApply(patch, null)
                        onDismiss()
                    }
                }
            },
            modifier = Modifier.fillMaxWidth().height(38.dp)
        ) {
            Text("保存修改", fontSize = 13.sp)
        }
    }
}

@Composable
private fun PasteTable(
    classes: List<RoomInfo>,
    onApply: (RoomMetaPatch, String?) -> Unit,
    onDismiss: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    var fileNotice by remember { mutableStateOf<String?>(null) }
    val plan = remember(text, classes) { SsidTable.plan(text, classes) }

    // 1.21.0：从文件导入 —— Excel(.xlsx) / CSV / TSV / 文本都先转成「每行一条、制表符分隔」，
    // 再交给 SsidTable 匹配（和粘贴走同一套规则）。各家文件管理器对 csv / xlsx 的 MIME
    // 报得不一致，所以选择器不过滤类型，由 SsidImport 按内容 + 扩展名识别并给明确提示。
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val loaded = runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                readBytesLimited(input, SsidImport.MAX_BYTES)
            } ?: return@runCatching SsidImport.Loaded(error = "打不开这个文件")
            SsidImport.fromBytes(bytes, displayNameOf(context, uri))
        }.getOrElse { SsidImport.Loaded(error = "读不出这个文件：${it.message ?: "格式不认识"}") }
        val error = loaded.error
        if (error != null) {
            fileNotice = error
        } else {
            val body = loaded.text.orEmpty()
            text = body
            val matched = SsidTable.plan(body, classes)
            fileNotice = if (matched.entries.isEmpty()) {
                "文件读到了，但没匹配上任何班级 —— 确认每行是「班号  SSID  [楼层/分组]」"
            } else {
                "已读入 ${matched.entries.size} 个班的对应关系，核对下面的预览再点「应用」"
            }
        }
    }

    Column {
        Text(
            text = "每行一条：班号  SSID  [楼层/分组]。空格、Tab、逗号、冒号、等号都行，" +
                "从 Excel 复制两列或三列直接粘贴，多余的列忽略。",
            style = MaterialTheme.typography.labelSmall,
            color = scheme.onSurfaceVariant
        )
        Spacer(Modifier.height(4.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(
                onClick = { importLauncher.launch(arrayOf("*/*")) },
                contentPadding = PaddingValues(horizontal = 6.dp)
            ) { Text("从文件导入（Excel / CSV / TSV）", fontSize = 12.sp) }
            Text(
                text = "也可以直接粘贴到下面",
                fontSize = 10.sp,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
                maxLines = 2
            )
        }
        fileNotice?.let { msg ->
            Spacer(Modifier.height(2.dp))
            Text(msg, style = MaterialTheme.typography.labelSmall, color = scheme.primary)
        }
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth().heightIn(min = 92.dp, max = 140.dp),
            placeholder = {
                Text(
                    "2601 HYZ-2501\n2602 HYZ-2502 3楼",
                    style = MaterialTheme.typography.labelSmall
                )
            },
            textStyle = MaterialTheme.typography.bodySmall
        )
        Spacer(Modifier.height(6.dp))
        if (text.isNotBlank()) {
            Text(
                text = buildString {
                    append("匹配 ${plan.entries.size} 个班")
                    if (plan.unmatched.isNotEmpty()) append(" · 未匹配 ${plan.unmatched.size} 行")
                    if (plan.invalid.isNotEmpty()) append(" · 无效 ${plan.invalid.size} 行")
                    if (plan.duplicates.isNotEmpty()) {
                        append(" · 重复取最后一行：${plan.duplicates.joinToString("、")}")
                    }
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (plan.entries.isEmpty()) scheme.error else scheme.primary
            )
            Spacer(Modifier.height(4.dp))
            LazyColumn(
                Modifier.fillMaxWidth().heightIn(max = 160.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                items(items = plan.entries, key = { it.room.id }) { entry ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = entry.room.fullName,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.width(78.dp)
                        )
                        Text(
                            text = entry.ssid,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = scheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        entry.group?.let {
                            Text("· $it", fontSize = 10.sp, color = scheme.onSurfaceVariant, maxLines = 1)
                        }
                    }
                }
                items(items = plan.invalid, key = { "inv-${it.line}" }) { p ->
                    Text(
                        text = "第 ${p.line} 行无效：${p.reason}（${p.text}）",
                        fontSize = 10.sp,
                        color = scheme.error,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                items(items = plan.unmatched, key = { "un-${it.line}" }) { p ->
                    Text(
                        text = "第 ${p.line} 行没匹配上：${p.reason}",
                        fontSize = 10.sp,
                        color = scheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Button(
            enabled = plan.hasWork,
            onClick = {
                val setSsids = plan.entries.associate { it.room.id to it.ssid }
                val setGroups = plan.entries
                    .mapNotNull { entry -> entry.group?.let { entry.room.id to it } }
                    .toMap()
                onApply(RoomMetaPatch(setSsids = setSsids, setGroups = setGroups), null)
                onDismiss()
            },
            modifier = Modifier.fillMaxWidth().height(38.dp)
        ) {
            Text("应用 ${plan.entries.size} 个班", fontSize = 13.sp)
        }
    }
}

/**
 * 「按规律批量设 WiFi」弹窗（1.15.0；1.22.0 / 1.24.0 两次加固闪退）。
 *
 * 先选一个楼层 / 路线分组（分组在「WiFi 对应表」或详情页里设），再填一个命名规律模板，
 * 下面实时预览每个班生成什么（已有旧值的标出来、有错的直接写原因），确认后才写入。
 *
 * 1.24.0：真机反馈 1.22.0 的 AlertDialog 版本仍会闪退。这次把整页改成和
 * 「批量填入楼层分组」同一种**全屏 Dialog + Surface + Column + LazyColumn**（那条路径已在
 * 真机验证稳定），不再用 AlertDialog 的文本槽 / 嵌套限高滚动；分组列表、模板、预览各自
 * 作为 LazyColumn 的一项，预览逐行按 room.id 做 key。同时所有计算（分组名列表、前缀绑定、
 * 模板预填、[SsidTemplate.plan]）都包了 `runCatching`：数据再脏也只显示提示 / 空列表，
 * 不会在点击时崩掉。若仍闪退，App 会把异常堆栈记到 `filesDir/last_crash.txt`，
 * 下次打开弹窗可一键复制（见 [com.fieldops.wifiinspect.data.CrashLog]）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SsidRuleDialog(
    classes: List<RoomInfo>,
    ssidMap: Map<String, String>,
    groupMap: Map<String, String>,
    /** 学校级预设（1.16.0 前缀；1.20.0 起也用来找「这个分组绑定的 SSID 前缀」预填模板）。 */
    presets: SchoolPresets = SchoolPresets(),
    onApply: (RoomMetaPatch, String?) -> Unit,
    onDismiss: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val insets = rememberModalSafeInsets()
    val prefixes = presets.ssidPrefixes
    // 1.24.0：全屏 Dialog 布局（不再嵌 AlertDialog / 嵌套滚动），计算全部兜底
    val groups = remember(classes, groupMap, presets) {
        runCatching { RoomGroups.names(classes, presets) { groupMap[it.id] } }
            .getOrElse { emptyList() }
    }
    var selected by remember(groups) { mutableStateOf(groups.firstOrNull().orEmpty()) }
    // 1.35.0：「全部楼层分组」一次生成 —— 设了分组的班跨楼栋一起套模板，
    // 前缀 / 楼栋 / 楼层由占位符 {p}/{b}/{f} 按各班自己的楼栋取值，序号按楼层重开
    var selectedAll by remember(groups) { mutableStateOf(false) }
    var template by remember(groups, presets) {
        mutableStateOf(
            runCatching { prefillTemplate(presets, groups.firstOrNull()) }.getOrDefault("")
        )
    }
    val rooms = remember(classes, groupMap, selected, selectedAll) {
        when {
            selectedAll -> classes.distinctBy { it.id }
                .filter { !RoomGroups.normalize(groupMap[it.id]).isNullOrEmpty() }
            selected.isEmpty() -> emptyList()
            else -> classes.filter { RoomGroups.normalize(groupMap[it.id]) == selected }
        }
    }
    val plan = remember(template, rooms, groupMap, presets) {
        runCatching {
            val p = SsidTemplate.plan(template, rooms, presets) { groupMap[it.id] }
            // LazyColumn 的 key 必须唯一：清单就算被改出重复 id，也不让预览列表崩
            p.copy(rows = p.rows.distinctBy { it.room.id })
        }.getOrElse { SsidTemplate.Plan("生成预览出错，请换个模板再试", emptyList()) }
    }

    Dialog(
        onDismissRequest = onDismiss,
        // 1.25.0：decorFitsSystemWindows = false —— 全屏弹窗自己用 insets 让开系统栏
        // （否则 Android 15 边到边下底部按钮会被导航栏压住，只露一条蓝边）。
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
                            text = "按规律设 WiFi",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "① 选分组（或全部楼层分组）→ ② 填命名规律 → ③ 核对预览后写入",
                            fontSize = 10.sp,
                            color = scheme.onSurfaceVariant
                        )
                    }
                    TextButton(onClick = onDismiss) { Text("取消") }
                }
                Spacer(Modifier.height(8.dp))

                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (groups.isEmpty()) {
                        item(key = "empty-groups") {
                            Text(
                                text = "还没有班级设过楼层 / 路线分组。先在「WiFi 对应表」的逐班编辑里" +
                                    "（或班级详情页的「手动设置」里）给班级填上分组，再回来按规律批量生成。",
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant
                            )
                        }
                    } else {
                        item(key = "groups") {
                            Column {
                                Text(
                                    text = "① 给哪个分组的班级设",
                                    fontSize = 11.sp,
                                    color = scheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(4.dp))
                                FlowRow(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    // 1.35.0：全部楼层分组 —— 跨楼栋一次生成；模板空着就按
                                    // 「前缀+楼层+序号」打底（有楼栋绑前缀用 {p}，没有就用 {f}）
                                    TabChip(
                                        label = "全部楼层分组",
                                        selected = selectedAll,
                                        onClick = {
                                            selectedAll = true
                                            if (template.isBlank()) {
                                                val hasBound = groups.any { g ->
                                                    runCatching { FloorPicker.boundPrefix(presets, g) }
                                                        .getOrNull() != null
                                                }
                                                template = if (hasBound) "{p}{f}-{idx}" else "{f}-{idx}"
                                            }
                                        }
                                    )
                                    groups.forEach { group ->
                                        val bound = runCatching {
                                            FloorPicker.boundPrefix(presets, group)
                                        }.getOrNull()
                                        TabChip(
                                            label = if (bound != null) "$group · $bound" else group,
                                            selected = !selectedAll && group == selected,
                                            onClick = {
                                                selectedAll = false
                                                selected = group
                                                // 1.20.0：这个分组绑了楼层前缀、模板还空着 → 顺手打底
                                                if (template.isBlank() && bound != null) {
                                                    template = FloorPicker.templateForPrefix(bound)
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                        }
                        item(key = "template") {
                            Column {
                                Text("② 命名规律", fontSize = 11.sp, color = scheme.onSurfaceVariant)
                                Spacer(Modifier.height(4.dp))
                                OutlinedTextField(
                                    value = template,
                                    onValueChange = { template = it },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true,
                                    placeholder = {
                                        Text(
                                            SsidTemplate.EXAMPLE,
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    },
                                    textStyle = MaterialTheme.typography.bodySmall
                                )
                                if (prefixes.isNotEmpty()) {
                                    Spacer(Modifier.height(6.dp))
                                    PrefixChips(
                                        prefixes = prefixes,
                                        current = template,
                                        label = "前缀预设（点一下加到模板最前面）",
                                        onPick = { prefix ->
                                            template = runCatching {
                                                SchoolPresetRules.applyPrefix(template, prefix, prefixes)
                                            }.getOrDefault(template)
                                        }
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "{floor} 分组名 · {b} 楼栋名 · {f} 楼层名 · {p} 楼栋绑定前缀 · " +
                                        "{code} 班号 · {no} 两位班序号 · {n} 班序号 · " +
                                        "{idx} 楼层内两位序号 · {i} 楼层内序号",
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp,
                                    color = scheme.onSurfaceVariant
                                )
                                plan.templateError?.let {
                                    Spacer(Modifier.height(4.dp))
                                    Text(it, color = scheme.error, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                        item(key = "summary") {
                            Text(
                                text = buildString {
                                    if (selectedAll) {
                                        append("全部楼层分组共 ${rooms.size} 个班（没设分组的班不参与）")
                                    } else {
                                        append("「$selected」共 ${rooms.size} 个班")
                                    }
                                    if (plan.hasWork) append("，将写入 ${plan.validRows.size} 个")
                                },
                                fontSize = 11.sp,
                                color = scheme.onSurfaceVariant
                            )
                        }
                        if (rooms.isEmpty()) {
                            item(key = "empty-rooms") {
                                Text(
                                    text = "这个分组现在还没有班级：到「WiFi 对应表 → 批量填入」或「逐班编辑」" +
                                        "把班级分到它下面，再回来按规律生成。",
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp,
                                    color = scheme.onSurfaceVariant
                                )
                            }
                        } else {
                            items(items = plan.rows, key = { it.room.id }) { row ->
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = row.room.fullName,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.width(80.dp)
                                    )
                                    Text("→", fontSize = 11.sp, color = scheme.onSurfaceVariant)
                                    Spacer(Modifier.width(4.dp))
                                    val ssid = row.ssid
                                    if (ssid != null) {
                                        val existed = ssidMap[row.room.id]
                                        val changed = existed != null && existed != ssid
                                        Text(
                                            text = if (changed) "$ssid（原 $existed）" else ssid,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = if (existed == null) scheme.primary else scheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                    } else {
                                        Text(
                                            text = row.error.orEmpty(),
                                            fontSize = 10.sp,
                                            color = scheme.error,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                // 1.28.0：底部按钮固定在底部自算安全区（读不到系统栏 inset 时兜底 48dp），
                // 不再只靠 navigationBarsPadding()（个别 ROM 的 Dialog 窗口读到 0 时按钮被压住）。
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, bottom = insets.bottom + 8.dp)
                ) {
                    Button(
                        enabled = plan.hasWork,
                        onClick = {
                            val patch = RoomMetaPatch(
                                setSsids = plan.validRows.associate { it.room.id to it.ssid.orEmpty() }
                            )
                            val scope = if (selectedAll) "全部楼层分组" else selected
                            onApply(
                                patch,
                                "已按规律给「$scope」的 ${patch.setSsids.size} 个班写入 WiFi 名"
                            )
                            onDismiss()
                        },
                        modifier = Modifier.fillMaxWidth().height(46.dp)
                    ) {
                        Text(
                            text = if (plan.hasWork) "写入 ${plan.validRows.size} 个" else "写入",
                            fontSize = 13.sp
                        )
                    }
                }
            }
        }
    }
}

/** 打开弹窗时，首个分组绑了前缀就直接把模板填成 `HYZ-{code}` 的样子。 */
private fun prefillTemplate(presets: SchoolPresets, group: String?): String {
    val bound = FloorPicker.boundPrefix(presets, group) ?: return ""
    return FloorPicker.templateForPrefix(bound)
}

/** 弹窗里的页签 / 分组选择小胶囊。 */
@Composable
private fun TabChip(label: String, selected: Boolean, onClick: () -> Unit) {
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

/**
 * 表格里的小输入框：不用 OutlinedTextField，一行放得下 SSID + 分组两个框。
 *
 * 1.36.0：右侧可带「自动 / 手动」小标（自动 = 按预设推导、没锁死；手动 = 手填过），
 * 输入框留空时用灰色占位显示自动推导值（留空 = 回到自动）。
 */
@Composable
private fun InlineField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    onFocus: () -> Unit = {},
    placeholder: String = "",
    tag: String? = null
) {
    val scheme = MaterialTheme.colorScheme
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodySmall.copy(
            color = scheme.onSurface,
            fontSize = 12.sp
        ),
        modifier = modifier
            .onFocusChanged { if (it.isFocused) onFocus() }
            .clip(RoundedCornerShape(6.dp))
            .background(scheme.surfaceVariant.copy(alpha = 0.55f))
            .padding(horizontal = 6.dp, vertical = 8.dp),
        decorationBox = { innerTextField ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty() && placeholder.isNotEmpty()) {
                        Text(
                            text = placeholder,
                            fontSize = 12.sp,
                            color = scheme.onSurfaceVariant.copy(alpha = 0.55f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    innerTextField()
                }
                if (tag != null) {
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = tag,
                        fontSize = 9.sp,
                        color = if (tag == "自动") scheme.primary else scheme.onSurfaceVariant
                    )
                }
            }
        }
    )
}

/**
 * 「楼层 / 分组」点击选择框（1.24.0 加下拉，1.27.0 改成点输入框弹选择）。
 *
 * 为什么去掉右侧 ▾：▾ 和 × 紧挨着，现场老点错（想清除结果开了下拉 / 想下拉点了清除）；
 * 现在整个输入框就是选择入口，点一下弹出层级选择 —— **先选楼栋 / 路线，再选这栋楼的
 * 楼层 / 房间号**，不再把「1号楼 101」「1号楼 102」…拍平成几十个选项挤在一起；
 * 弹窗底部仍留手写框，不在预设里的分组名照样能填。
 */
@Composable
private fun GroupField(
    roomLabel: String,
    value: String,
    onValueChange: (String) -> Unit,
    presets: SchoolPresets,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    var opening by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(scheme.surfaceVariant.copy(alpha = 0.55f))
                .clickable { opening = true }
                .padding(horizontal = 5.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = value.ifBlank { "选楼层/分组" },
                fontSize = if (value.isBlank()) 11.sp else 12.sp,
                color = if (value.isBlank()) {
                    scheme.onSurfaceVariant.copy(alpha = 0.7f)
                } else {
                    scheme.onSurface
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (opening) {
            GroupPickDialog(
                roomLabel = roomLabel,
                initial = value,
                presets = presets,
                onConfirm = {
                    onValueChange(it)
                    opening = false
                },
                onDismiss = { opening = false }
            )
        }
    }
}

/**
 * 「楼层 / 分组」层级选择弹窗（1.27.0）：① 选楼栋 / 路线 → ② 选这栋楼的楼层 / 房间号
 * → ③ 也可在底部手写 / 修改。楼栋与楼层分开列，避免「楼栋+楼层」合并后选项爆炸。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GroupPickDialog(
    roomLabel: String,
    initial: String,
    presets: SchoolPresets,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val insets = rememberModalSafeInsets()
    val buildings = remember(presets) {
        runCatching {
            presets.buildings.map { SchoolPresetRules.normalizeBuilding(it) }
                .filter { it.isNotEmpty() }
                .distinct()
        }.getOrElse { emptyList() }
    }
    val parsed = remember(initial, presets) {
        runCatching { FloorPicker.parse(initial, presets) }.getOrNull()
    }
    var building by remember { mutableStateOf(parsed?.building) }
    var manual by remember { mutableStateOf(initial) }
    val currentBuilding = building
    val floors = remember(currentBuilding, presets) {
        currentBuilding?.let { b ->
            runCatching { presets.floorsOf(b) }.getOrElse { emptyList() }
        }.orEmpty()
    }
    val manualError = remember(manual) {
        runCatching { RoomGroups.validate(manual) }.getOrNull()
    }
    Dialog(
        onDismissRequest = onDismiss,
        // 1.28.0：不再用 AlertDialog —— 它的「确定」按钮会随 430dp 滚动区 / 软键盘被挤出屏幕，
        // 现场反馈「下方确认按钮还是没显示」。改成和「批量填入 / 按规律设 WiFi」同一套全屏布局：
        // 中间内容单独滚动，底部「确定」固定在最下方，并按自算安全边距让开系统栏 / 导航栏 / 键盘。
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
                    .imePadding()
                    .padding(start = 12.dp, end = 12.dp, top = 8.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "「$roomLabel」的楼层 / 分组",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onDismiss) { Text("取消") }
                }
                Spacer(Modifier.height(8.dp))
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    item(key = "pick") {
                        Column {
                            if (buildings.isEmpty()) {
                                Text(
                                    text = "学校预设里还没设楼栋 / 路线；可以直接在下面手写分组名（例如 3楼、东楼梯），" +
                                        "或去学校列表「管理 → 预设」里加楼栋 / 楼层。",
                                    fontSize = 11.sp,
                                    lineHeight = 15.sp,
                                    color = scheme.onSurfaceVariant
                                )
                            } else {
                                Text(
                                    text = "① 选楼栋 / 路线（楼层不用选也能确定）",
                                    fontSize = 11.sp,
                                    color = scheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(5.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    buildings.forEach { b ->
                                        val selected = building?.let {
                                            SchoolPresetRules.normalizeBuilding(it)
                                                .equals(SchoolPresetRules.normalizeBuilding(b), ignoreCase = true)
                                        } == true
                                        PickerChip(
                                            text = b,
                                            selected = selected,
                                            onClick = {
                                                building = b
                                                // 只点楼栋 = 先按「楼栋名」填；下面点楼层会覆盖成「楼栋 楼层」
                                                manual = b
                                            }
                                        )
                                    }
                                }
                                if (currentBuilding != null) {
                                    Spacer(Modifier.height(10.dp))
                                    Text(
                                        text = "② 选「$currentBuilding」的楼层 / 房间号（可不选：只留楼栋名也行）",
                                        fontSize = 11.sp,
                                        lineHeight = 15.sp,
                                        color = scheme.onSurfaceVariant
                                    )
                                    Spacer(Modifier.height(5.dp))
                                    if (floors.isEmpty()) {
                                        Text(
                                            text = "这栋楼还没设楼层 / 房间号；可去学校预设里加，或直接在下面手写。",
                                            fontSize = 11.sp,
                                            lineHeight = 15.sp,
                                            color = scheme.onSurfaceVariant
                                        )
                                    } else {
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            floors.forEach { floor ->
                                                val composed = runCatching {
                                                    FloorPicker.compose(currentBuilding, floor)
                                                }.getOrNull().orEmpty()
                                                val selected = composed.isNotEmpty() &&
                                                    manual.trim().equals(composed, ignoreCase = true)
                                                PickerChip(
                                                    text = floor,
                                                    selected = selected,
                                                    onClick = { if (composed.isNotEmpty()) manual = composed }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = "③ 也可直接手写 / 修改分组名（不选楼层也行）",
                                fontSize = 11.sp,
                                color = scheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(4.dp))
                            OutlinedTextField(
                                value = manual,
                                onValueChange = { manual = it.take(RoomGroups.MAX_LENGTH) },
                                singleLine = true,
                                isError = manualError != null,
                                placeholder = { Text("例如：1号楼 3楼 / 3楼 / 东楼梯", fontSize = 12.sp) },
                                supportingText = manualError?.let { err -> { Text(err, fontSize = 11.sp) } },
                                textStyle = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
                // 1.28.0：确定按钮固定在底部安全区（不再放在 AlertDialog 的 confirmButton）
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, bottom = insets.bottom + 8.dp)
                ) {
                    Button(
                        onClick = { onConfirm(manual.trim()) },
                        enabled = manualError == null,
                        modifier = Modifier.fillMaxWidth().height(46.dp)
                    ) {
                        Text("确定", fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

/**
 * 逐班草稿 vs 原值 → 一次批量修改。
 *
 * 返回 `(patch, error)`：error 非空说明有 SSID / 分组不合法（找不到哪个班不行）；
 * 两者都没问题时 patch 可能为空（= 没有改动）。
 */
private fun diffMeta(
    classes: List<RoomInfo>,
    ssidMap: Map<String, String>,
    autoSsidMap: Map<String, String>,
    groupMap: Map<String, String>,
    ssidDraft: Map<String, String>,
    groupDraft: Map<String, String>
): Pair<RoomMetaPatch?, String?> {
    val setSsids = LinkedHashMap<String, String>()
    val clearSsids = LinkedHashSet<String>()
    val setGroups = LinkedHashMap<String, String>()
    val clearGroups = LinkedHashSet<String>()
    classes.forEach { room ->
        val ssid = SsidRules.normalize(ssidDraft[room.id].orEmpty())
        if (ssid.isNotEmpty()) {
            SsidRules.validate(ssid)?.let { return null to "${room.fullName}：$it" }
        }
        val manualOld = ssidMap[room.id].orEmpty()
        val autoOld = autoSsidMap[room.id].orEmpty()
        // 1.36.0：草稿留空、或等于自动推导值 → 都不该锁成手动（原本手动锁着的顺手解锁回自动）；
        // 只有改成别的值才写进手动表（以手动为准，不随分组 / 顺序漂）
        if (ssid.isEmpty() || ssid == autoOld) {
            if (manualOld.isNotEmpty()) clearSsids += room.id
        } else if (ssid != manualOld) {
            setSsids[room.id] = ssid
        }

        val rawGroup = groupDraft[room.id].orEmpty()
        RoomGroups.validate(rawGroup)?.let { return null to "${room.fullName}：$it" }
        val group = RoomGroups.normalize(rawGroup).orEmpty()
        val oldGroup = groupMap[room.id].orEmpty()
        if (group.isEmpty()) {
            if (oldGroup.isNotEmpty()) clearGroups += room.id
        } else if (group != oldGroup) {
            setGroups[room.id] = group
        }
    }
    return RoomMetaPatch(setSsids, clearSsids, setGroups, clearGroups) to null
}

/** 系统文件选择器的 Uri 取显示文件名；拿不到返回 null（只用来辅助判断 .xlsx）。 */
private fun displayNameOf(context: Context, uri: Uri): String? =
    runCatching {
        context.contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    }.getOrNull()

/** 最多读 [limit] 字节；超过时返回 limit + 1 字节，让 SsidImport 按「文件太大」报错而不整读大文件。 */
private fun readBytesLimited(input: InputStream, limit: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val chunk = ByteArray(16 * 1024)
    while (true) {
        val n = input.read(chunk)
        if (n < 0) break
        if (out.size() + n > limit) {
            out.write(chunk, 0, (limit - out.size()).coerceAtLeast(0))
            return out.toByteArray() + 0x00.toByte()
        }
        out.write(chunk, 0, n)
    }
    return out.toByteArray()
}
