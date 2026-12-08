package com.fieldops.wifiinspect.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fieldops.wifiinspect.data.RoomInfo

/**
 * WiFi 切换弹层（自建，不调系统面板）。
 *
 * 为什么不用系统的 `Settings.Panel.ACTION_WIFI`：那个面板是系统 UI，改不了标题、
 * 改不了密度，48 个班的 SSID 混在整栋楼的几十个热点里，现场得靠肉眼一个个找。
 * 自建之后只需要回答一个问题 ——「这个班该连哪个」，答案本来就在清单里。
 *
 * 连接走 `WifiNetworkSpecifier`（见 WifiConnector）：系统会弹一次确认框，
 * 这是 Android 的硬约束，绕不过去。所以文案要提前把这一步讲明白，
 * 否则用户以为是 App 卡住了。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WifiPickerSheet(
    room: RoomInfo,
    state: InspectionUiState,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onRemember: () -> Unit,
    onOpenSystemWifi: () -> Unit,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scheme = MaterialTheme.colorScheme

    val expected = state.recordOf(room)?.expectedSsid
    val current = state.wifi.ssid
    val linked = state.linkedSsid
    val connecting = state.wifiConnecting

    // 已连在目标上：优先看连接回调（权威），退回系统读到的名字
    val onTarget = expected != null &&
        (linked.equals(expected, ignoreCase = true) || current.equals(expected, ignoreCase = true))
    // 没记录目标时不重复报"当前是谁" —— 上面的卡片已经把当前 SSID 摆在按钮上了
    val onOther = expected != null && !onTarget && current != null

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = scheme.surface
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "切换 WiFi",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = room.fullName,
                    fontSize = 12.sp,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onRefresh) {
                    Text("刷新", fontSize = 13.sp)
                }
            }

            Spacer(Modifier.height(4.dp))

            // ---- 本班目标卡片 ----
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(scheme.surfaceVariant.copy(alpha = 0.55f))
                    .border(
                        1.dp,
                        if (onTarget) scheme.primary.copy(alpha = 0.55f)
                        else scheme.outline.copy(alpha = 0.25f),
                        RoundedCornerShape(14.dp)
                    )
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(if (onTarget) scheme.primary else scheme.outline)
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = if (onTarget) "本班 WiFi · 已连接" else "本班 WiFi",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (onTarget) scheme.primary else scheme.onSurfaceVariant
                    )
                }

                Spacer(Modifier.height(6.dp))

                if (expected == null) {
                    Text(
                        text = "还没有记录",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = scheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "先连上本班的网络测一次速，SSID 会自动记下来；之后每次进这个班都能一键连。",
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = scheme.onSurfaceVariant
                    )
                    if (current != null) {
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton(
                            onClick = onRemember,
                            modifier = Modifier.height(36.dp),
                            contentPadding = PaddingValues(
                                horizontal = 14.dp
                            )
                        ) {
                            Text("把当前「$current」记为本班", fontSize = 12.sp, maxLines = 1)
                        }
                    } else {
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = onOpenSystemWifi,
                            modifier = Modifier.height(36.dp),
                            contentPadding = PaddingValues(
                                horizontal = 14.dp
                            )
                        ) {
                            Text("打开系统 WiFi 列表", fontSize = 12.sp)
                        }
                    }
                } else {
                    Text(
                        text = expected,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        color = scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(10.dp))

                    when {
                        connecting -> Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = scheme.primary
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = "正在连接…（系统弹框里点「连接」）",
                                fontSize = 12.sp,
                                color = scheme.primary
                            )
                        }

                        onTarget -> Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "这条链路已经在用了",
                                fontSize = 12.sp,
                                color = scheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                            if (linked != null) {
                                TextButton(onClick = onDisconnect) {
                                    Text("断开", fontSize = 12.sp, color = scheme.error)
                                }
                            }
                        }

                        else -> Button(
                            onClick = onConnect,
                            modifier = Modifier.fillMaxWidth().height(42.dp),
                            contentPadding = PaddingValues(
                                horizontal = 14.dp
                            )
                        ) {
                            Text("连接本班 WiFi", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }

            // ---- 当前连的是别的网 ----
            if (onOther) {
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "当前：",
                        fontSize = 12.sp,
                        color = scheme.onSurfaceVariant
                    )
                    Text(
                        text = current ?: "",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (expected != null) scheme.error else scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (expected != null) {
                    Text(
                        text = "不是本班的网，测出来的数据不能算",
                        fontSize = 11.sp,
                        color = scheme.error
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            // ---- 说明 ----
            Text(
                text = "· 连接由本 App 建立，退出 App 或换班时会自动断开，不会写进系统的 WiFi 记录。\n" +
                    "· 连接只会影响本 App 走的流量，不会改变手机的默认网络。",
                fontSize = 11.sp,
                lineHeight = 16.sp,
                color = scheme.onSurfaceVariant
            )

            Spacer(Modifier.height(16.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onOpenSystemWifi,
                    modifier = Modifier.weight(1f).height(42.dp),
                    contentPadding = PaddingValues(
                        horizontal = 8.dp
                    )
                ) {
                    Text("系统 WiFi 列表", fontSize = 13.sp, maxLines = 1)
                }
                Button(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f).height(42.dp),
                    colors = ButtonDefaults.buttonColors()
                ) {
                    Text("关闭", fontSize = 14.sp)
                }
            }

            Spacer(Modifier.height(10.dp))
        }
    }
}
