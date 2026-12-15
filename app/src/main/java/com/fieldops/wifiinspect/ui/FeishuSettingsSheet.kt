package com.fieldops.wifiinspect.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fieldops.wifiinspect.data.FeishuConfig
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 飞书同步的设置与手动操作。
 *
 * 做成**一整块面板**而不是分散在几个页面里：这里的每一项（凭证 / 表格 / 初始化 /
 * 立即同步）单独看都没意义，用户是"一次配好"或"现在出问题了要查"两种场景，
 * 分散就要来回跳。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeishuSettingsSheet(
    state: InspectionUiState,
    onSave: (appId: String, appSecret: String, link: String) -> Unit,
    onTest: () -> Unit,
    onSync: () -> Unit,
    onInitWeeks: () -> Unit,
    onUnbind: () -> Unit,
    onClearNotice: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var appId by rememberSaveable { mutableStateOf(state.feishuAppId) }
    var appSecret by rememberSaveable { mutableStateOf("") }
    var link by rememberSaveable { mutableStateOf(state.feishuLink) }
    var confirmUnbind by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme

    // 已经在别处配好了（例如刚解绑完）就同步一次，免得输入框和真实配置对不上
    val configuredAppId = state.feishuAppId
    val configuredLink = state.feishuLink

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp)
        ) {
            Text("飞书同步", fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                text = "把每周的巡检结果写到一张飞书多维表格里：一行一周、一列一班。" +
                    "配置一次，之后每次归档自动同步；没网时先排队，联网自动补。",
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant
            )

            Spacer(Modifier.height(16.dp))
            Text("① 应用凭证", fontWeight = FontWeight.Medium, fontSize = 14.sp)
            Spacer(Modifier.height(2.dp))
            Text(
                text = "飞书开放平台 → 自建应用 → 凭证与基础信息。权限只要 bitable:app，" +
                    "记得「创建版本 → 申请发布」，否则拿到 token 也没有权限。",
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = appId,
                onValueChange = { appId = it },
                label = { Text("App ID") },
                placeholder = { Text("cli_xxxxxxxxxxxx") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            FeishuConfig.hintOf(appId)?.let { hint ->
                Spacer(Modifier.height(4.dp))
                Text(hint, style = MaterialTheme.typography.bodySmall, color = scheme.error)
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = appSecret,
                onValueChange = { appSecret = it },
                label = { Text("App Secret") },
                placeholder = {
                    Text(
                        if (state.feishuSecretMask.isEmpty()) {
                            "粘贴 App Secret"
                        } else {
                            "已保存 ${state.feishuSecretMask}，留空表示不修改"
                        }
                    )
                },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(16.dp))
            Text("② 表格链接", fontWeight = FontWeight.Medium, fontSize = 14.sp)
            Spacer(Modifier.height(2.dp))
            Text(
                text = "还没有表？在飞书「云文档」→ 新建 → 多维表格（空白那张，别用电子表格）。" +
                    "把浏览器地址栏整条链接复制过来：/base/… 或知识库里的 /wiki/… 都行" +
                    "（/wiki/ 的链接还要多开「查看知识空间节点信息」权限并把应用加进该知识库成员）。" +
                    "再把应用加成可编辑协作者：表右上角 ⋯ → 更多 → 添加文档应用。",
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = link,
                onValueChange = { link = it },
                label = { Text("多维表格链接") },
                placeholder = { Text("https://…/base/…?table=…") },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = { onSave(appId, appSecret, link) },
                    enabled = !state.feishuBusy
                ) { Text("保存并测试") }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = onTest, enabled = !state.feishuBusy) {
                    Text("测试连接")
                }
            }

            // -------------------------------------------------- 状态
            Spacer(Modifier.height(14.dp))
            FeishuStatusCard(
                ready = state.feishuReady,
                pending = state.feishuPending,
                lastSyncAt = state.feishuLastSyncAt,
                stage = state.feishuStage,
                report = state.feishuReport,
                error = state.feishuError,
                busy = state.feishuBusy,
                onClearNotice = onClearNotice
            )

            // -------------------------------------------------- 操作
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = onSync,
                    enabled = !state.feishuBusy && state.feishuReady,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        if (state.feishuPending > 0) {
                            "立即同步（${state.feishuPending}）"
                        } else {
                            "立即同步"
                        }
                    )
                }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(
                    onClick = onInitWeeks,
                    enabled = !state.feishuBusy && state.feishuReady,
                    modifier = Modifier.weight(1f)
                ) { Text("初始化 20 行") }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = "「初始化 20 行」按开学日期把第 1~20 周的周行一次建好，" +
                    "已经存在的行不会动。列分组要进飞书手动拖一次 —— 开放平台没有分组接口。",
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant
            )

            if (state.feishuReady) {
                Spacer(Modifier.height(10.dp))
                TextButton(onClick = { confirmUnbind = true }, enabled = !state.feishuBusy) {
                    Text("解绑这所学校的表格", color = scheme.error)
                }
            }

            // 回显当前已保存的内容，确认输入框和真实配置是不是一回事
            if (configuredAppId.isNotEmpty() || configuredLink.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "已保存：${configuredAppId.ifEmpty { "（无 App ID）" }}",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant
                )
            }
        }
    }

    if (confirmUnbind) {
        AlertDialog(
            onDismissRequest = { confirmUnbind = false },
            title = { Text("解绑这张表格？") },
            text = {
                Text(
                    "只删本机上的绑定和待同步队列，飞书里已经写进去的数据不动，" +
                        "App ID / Secret 也保留（换表不用重填）。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmUnbind = false
                    onUnbind()
                    onDismiss()
                }) { Text("解绑") }
            },
            dismissButton = {
                TextButton(onClick = { confirmUnbind = false }) { Text("取消") }
            }
        )
    }
}

/**
 * 状态卡：能不能连、还差几条、上次什么时候成功的、正在干什么、错在哪。
 *
 * 全部塞在一张卡里而不是分几行零散文字：出问题时用户需要一个地方**完整读完**
 * 现状，而不是在界面上找"刚才那句话去哪了"。
 */
@Composable
private fun FeishuStatusCard(
    ready: Boolean,
    pending: Int,
    lastSyncAt: Long,
    stage: String?,
    report: String?,
    error: String?,
    busy: Boolean,
    onClearNotice: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (ready) "● 已连接" else "○ 未连接",
                color = if (ready) scheme.primary else scheme.onSurfaceVariant,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = buildString {
                    append("待同步 $pending 条")
                    if (lastSyncAt > 0) {
                        append(" · 上次 ")
                        append(timeText(lastSyncAt))
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant
            )
        }
        if (busy || stage != null) {
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(Modifier.fillMaxWidth())
            if (stage != null) {
                Spacer(Modifier.height(4.dp))
                Text(stage, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
        }
        if (error != null) {
            Spacer(Modifier.height(6.dp))
            Text(error, style = MaterialTheme.typography.bodySmall, color = scheme.error)
            TextButton(
                onClick = onClearNotice,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
            ) { Text("知道了", fontSize = 12.sp) }
        } else if (report != null) {
            Spacer(Modifier.height(6.dp))
            Text(report, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
    }
}

private fun timeText(epochMs: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date(epochMs))
