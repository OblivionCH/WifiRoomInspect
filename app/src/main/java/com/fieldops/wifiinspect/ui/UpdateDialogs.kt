package com.fieldops.wifiinspect.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fieldops.wifiinspect.data.UpdateConfig
import com.fieldops.wifiinspect.data.UpdateError
import com.fieldops.wifiinspect.data.UpdateManifest
import com.fieldops.wifiinspect.data.UpdateMirror

/**
 * 在线升级的全部弹窗：检查中 / 已是最新 / 发现新版本 / 下载中 / 就绪待安装 / 失败。
 *
 * 放在 `AppRoot` 最外层，**不管当前停在哪一页都能弹** —— 自动检查是在冷启动时做的，
 * 用户往往已经点进某所学校了，只挂在「学校列表」上的话就永远看不见。
 *
 * 失败文案一律来自 [UpdateError]，这里不做任何异常拼接，保证界面上不出现英文原文。
 */
@Composable
fun UpdateDialogs(
    state: UpdateUiState,
    onDownload: () -> Unit,
    onInstall: () -> Unit,
    onRetryCheck: () -> Unit,
    onDismiss: () -> Unit,
    onSaveSource: (String, String) -> String?
) {
    // 弹窗整个关掉（stage 回 IDLE）时，顺手把「正在改更新源」也收起，
    // 否则下次再弹新版本出来会直接显示输入框
    var showSource by remember { mutableStateOf(false) }
    LaunchedEffect(state.stage) {
        if (state.stage == UpdateStage.IDLE) showSource = false
    }

    if (!state.showDialog) return

    if (showSource) {
        UpdateSourceDialog(
            initialUrl = state.customUrl,
            initialMirror = state.customMirror,
            onSave = onSaveSource,
            onDismiss = { showSource = false }
        )
        return
    }

    val release = state.release
    val openSource: (() -> Unit)? = when (state.stage) {
        UpdateStage.AVAILABLE, UpdateStage.LATEST, UpdateStage.ERROR -> ({ showSource = true })
        else -> null
    }

    when (state.stage) {
        UpdateStage.IDLE -> {}

        UpdateStage.CHECKING -> AlertDialog(
            onDismissRequest = {},
            title = { Text("正在检查更新") },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("正在读取版本信息…", fontSize = 14.sp)
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        )

        UpdateStage.LATEST -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("已是最新版本") },
            text = {
                Column {
                    Text(
                        text = "当前版本 v${state.localVersionName.ifEmpty { "?" }} 已经是最新，不用升级。",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    val latestName = release?.versionName.orEmpty()
                    if (latestName.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "更新源上最新版本：v$latestName",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (openSource != null) {
                        Spacer(Modifier.height(6.dp))
                        SourceLink(onClick = openSource)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onDismiss) { Text("知道了") }
            }
        )

        UpdateStage.AVAILABLE -> if (release != null) {
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("发现新版本 v${release.versionName}") },
                text = {
                    Column {
                        val current = state.localVersionName.ifEmpty { "?" }
                        val sizeText = if (release.sizeBytes > 0) {
                            " · 安装包 ${UpdateManifest.formatSize(release.sizeBytes)}"
                        } else {
                            ""
                        }
                        Text(
                            text = "当前版本 v$current$sizeText",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (release.notes.isNotBlank()) {
                            Spacer(Modifier.height(10.dp))
                            // 1.19.0：更新说明统一 14sp / 行高 20sp，长文滚动区不变
                            Text(
                                text = release.notes,
                                style = MaterialTheme.typography.bodyMedium,
                                lineHeight = 20.sp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 180.dp)
                                    .verticalScroll(rememberScrollState())
                            )
                        }
                        if (openSource != null) {
                            Spacer(Modifier.height(6.dp))
                            SourceLink(onClick = openSource)
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = onDownload) { Text("立即更新") }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss) { Text("稍后") }
                }
            )
        }

        UpdateStage.DOWNLOADING -> AlertDialog(
            // 下载中点外面不关：误触就要重下 7 MB，必须明确点「取消」
            onDismissRequest = {},
            title = { Text("正在下载 v${release?.versionName.orEmpty()}") },
            text = {
                Column {
                    val progress = state.progress
                    if (progress != null) {
                        LinearProgressIndicator(
                            progress = { progress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = downloadText(state),
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    state.message?.takeIf { it.isNotBlank() }?.let { hint ->
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = hint,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        )

        UpdateStage.READY -> if (release != null) {
            val hint = state.message
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("安装包已就绪") },
                text = {
                    Column {
                        Text(
                            text = "v${release.versionName} 已下载并通过校验，点「安装」交给系统安装器。",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        if (hint != null) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = hint,
                                fontSize = 13.sp,
                                color = if (state.awaitingPermission) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.error
                                }
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "装完会保留所有学校数据和巡检记录。",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = onInstall) { Text("安装") }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss) { Text("稍后") }
                }
            )
        }

        UpdateStage.ERROR -> AlertDialog(
            onDismissRequest = onDismiss,
            title = {
                Text(
                    if (release != null) "下载 v${release.versionName} 失败" else "检查更新失败"
                )
            },
            text = {
                Column {
                    Text(
                        text = state.message?.takeIf { it.isNotBlank() } ?: UpdateError.FALLBACK,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (release != null) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "安装包还没有下好，点「重试」会重新下载。",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (openSource != null) {
                        Spacer(Modifier.height(6.dp))
                        SourceLink(onClick = openSource)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = if (release != null) onDownload else onRetryCheck) {
                    Text("重试")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) { Text("关闭") }
            }
        )
    }
}

private fun downloadText(state: UpdateUiState): String {
    val total = state.total
    val done = state.downloaded
    return if (total > 0) {
        val percent = (done * 100 / total).coerceIn(0, 100)
        "已下载 ${UpdateManifest.formatSize(done)} / ${UpdateManifest.formatSize(total)}（$percent%）"
    } else {
        "已下载 ${UpdateManifest.formatSize(done)}"
    }
}

@Composable
private fun SourceLink(onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(
            onClick = onClick,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
        ) {
            Text("更新源", fontSize = 12.sp)
        }
    }
}

/**
 * 自定义更新源（`update.json` 地址 + 下载镜像前缀）设置框。
 *
 * 清单留空恢复默认 GitHub Releases；镜像留空 = 直连失败时用内置镜像，填了先走自定义镜像。
 * 格式问题在输入框下面实时提示（不必等点保存才报错）；真正能不能连上，点「检查更新」才知道。
 */
@Composable
private fun UpdateSourceDialog(
    initialUrl: String,
    initialMirror: String,
    onSave: (String, String) -> String?,
    onDismiss: () -> Unit
) {
    var url by rememberSaveable(initialUrl) { mutableStateOf(initialUrl) }
    var mirror by rememberSaveable(initialMirror) { mutableStateOf(initialMirror) }
    var saveError by remember { mutableStateOf<String?>(null) }
    val liveUrlError = remember(url) { UpdateConfig.validateUrl(url) }
    val liveMirrorError = remember(mirror) { UpdateMirror.validatePrefix(mirror) }
    val canSave = liveUrlError == null && liveMirrorError == null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("更新源") },
        text = {
            Column {
                OutlinedTextField(
                    value = url,
                    onValueChange = {
                        url = it.take(UpdateConfig.MAX_URL_LENGTH + 20)
                        saveError = null
                    },
                    label = { Text("版本清单地址（update.json）") },
                    placeholder = { Text("留空 = 默认 GitHub 发布页") },
                    singleLine = true,
                    isError = liveUrlError != null,
                    supportingText = {
                        Text(
                            text = liveUrlError ?: "留空就用 GitHub 发布页；填了自定义地址就完全改用它",
                            color = if (liveUrlError != null) {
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
                OutlinedTextField(
                    value = mirror,
                    onValueChange = {
                        mirror = it.take(UpdateMirror.MAX_PREFIX_LENGTH + 20)
                        saveError = null
                    },
                    label = { Text("下载镜像前缀（可选）") },
                    placeholder = { Text("留空 = 直连失败时自动换内置镜像") },
                    singleLine = true,
                    isError = liveMirrorError != null,
                    supportingText = {
                        Text(
                            text = liveMirrorError ?: "留空：直连 GitHub 失败自动换内置镜像；填了先走它" +
                                "（如 https://ghfast.top/，或 https://镜像/?url={url}）",
                            color = if (liveMirrorError != null) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "清单是一个 JSON 文件，至少要有 versionCode、versionName、apkUrl；\n" +
                        "可选 size（字节）、sha256（校验用）、notes（更新说明）。\n" +
                        "安装包下载都会再核对 size / sha256，镜像传坏了不会装。",
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (saveError != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = saveError.orEmpty(),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = canSave,
                onClick = {
                    val error = onSave(url, mirror)
                    if (error == null) onDismiss() else saveError = error
                }
            ) {
                Text("保存", fontWeight = FontWeight.Medium)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}
