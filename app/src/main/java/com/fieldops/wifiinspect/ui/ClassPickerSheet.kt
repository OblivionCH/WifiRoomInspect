package com.fieldops.wifiinspect.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fieldops.wifiinspect.data.RoomInfo

/**
 * 班级快速切换弹层。
 *
 * 为什么用底部弹层而不是对话框：48 个格子对话框装不下，得在很窄的区域里滚；
 * 弹层可以拉到半屏以上，手指也够得着，往下滑就关掉。
 *
 * 格子配色和副标题都和主页列表**完全一致**（白 / 浅黄 / 浅绿，副标题是绑定的
 * WiFi 名、没记过才退回状态文字），现场不用重新学一套图例。一致性在这里是有
 * 功能的：同一个班在两处显示同一个 SSID，绑错了才看得见 —— 如果这里只写
 * 「已完成」，绑错的那次只有在进详情、或者回到主页时才会暴露。
 *
 * 当前正在看的班用一圈主色描边 + 反白标出来，避免"点了半天还在原来这个班"。
 *
 * 底部固定「下一个未完成」—— 现场最常见的动作就是"接着往下走"，
 * 有这个按钮就不用回主页再找。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ClassPickerSheet(
    state: InspectionUiState,
    currentId: String,
    onPick: (RoomInfo) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val gridState = rememberLazyGridState()
    val scheme = MaterialTheme.colorScheme
    val grades = state.classes.map { it.grade }.distinct()
    val nextUndone = nextUndoneRoom(state, currentId)
    val current = state.classes.firstOrNull { it.id == currentId }
    val density = LocalDensity.current

    // 打开时把当前班滚到可视区**中间**。
    // 光 scrollToItem 会把它顶到最上面，上面是空的，看不出自己在哪一组；
    // 先滚到该项、再往回退半个视口，它就落在中间了。
    LaunchedEffect(currentId) {
        val index = flatIndexOf(state, grades, currentId)
        if (index < 0) return@LaunchedEffect
        gridState.scrollToItem(index)
        val viewport = gridState.layoutInfo.viewportSize.height
        if (viewport > 0) {
            val tile = with(density) { 46.dp.toPx() }
            gridState.scrollBy(-((viewport - tile) / 2f).coerceAtLeast(0f))
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = scheme.surface
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp)
                .navigationBarsPadding()
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "切换到班级",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = "${state.doneCount}/${state.totalCount} 已完成",
                    fontSize = 12.sp,
                    color = scheme.onSurfaceVariant
                )
            }

            // 当前班单独说一遍。滚到中间只是"尽量"，48 格在小屏上还是有偏差，
            // 这行文字是无论如何都看得见的兜底
            if (current != null) {
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(scheme.primary)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "当前：${current.fullName}",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = scheme.primary
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // 高度给个上限，让弹层最多占屏幕大半；内容再多就在里面滚
            LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                state = gridState,
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                grades.forEach { grade ->
                    item(key = "g-$grade", span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            text = grade,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = scheme.primary,
                            modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                        )
                    }
                    items(items = state.classesOf(grade), key = { it.id }) { room ->
                        PickerTile(
                            room = room,
                            record = state.manifest.rooms[room.id],
                            // 副标题显示"这个班绑的 WiFi"，和主页格子同一套规则。
                            // 在这里看到绑定值，才能顺手发现绑错的 —— 绑错了的表现是
                            // "某班的网名不是这个班的"，只有把名字摆出来才看得见
                            expectedSsid = state.ssidOf(room),
                            currentSsid = state.wifi.ssid,
                            selected = room.id == currentId,
                            onClick = { onPick(room) }
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = { nextUndone?.let(onPick) },
                    enabled = nextUndone != null,
                    modifier = Modifier.weight(1f).height(42.dp)
                ) {
                    Text("下一个未完成", fontSize = 14.sp)
                }
                Button(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f).height(42.dp)
                ) {
                    Text("关闭", fontSize = 14.sp)
                }
            }

            Spacer(Modifier.height(8.dp))
        }
    }
}

/**
 * 当前班在网格里的线性下标。
 *
 * 必须和上面 `LazyVerticalGrid` 的发射顺序完全一致：每个年级先一个跨列的
 * 标题项，再是它的班级。少算一个标题项就会滚偏一行。
 */
private fun flatIndexOf(
    state: InspectionUiState,
    grades: List<String>,
    roomId: String
): Int {
    var index = 0
    grades.forEach { grade ->
        index++ // 年级标题占一项
        state.classesOf(grade).forEach { room ->
            if (room.id == roomId) return index
            index++
        }
    }
    return -1
}

/** 从当前班往后找第一个还没归档的；到末尾就从头绕一圈。全都完成时返回 null。 */
private fun nextUndoneRoom(state: InspectionUiState, currentId: String): RoomInfo? {
    val list = state.classes
    if (list.isEmpty()) return null
    val start = list.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
    for (offset in 1..list.size) {
        val room = list[(start + offset) % list.size]
        if (state.manifest.rooms[room.id]?.done != true) return room
    }
    return null
}

@Composable
private fun PickerTile(
    room: RoomInfo,
    record: com.fieldops.wifiinspect.data.RoomRecord?,
    expectedSsid: String?,
    currentSsid: String?,
    selected: Boolean,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val done = TileLabeling.isDone(record)
    // 八档结论，和主页、状态图同一份判定（1.20.0：只看测速落盘的 SSID，不看当前连接）
    val verdict = TileLabeling.verdict(record, expectedSsid)

    // 选中的格子直接反白（主色底 + onPrimary 字），比只描一圈边好认得多 ——
    // 48 格里找"我在哪"，扫一眼颜色就够了，不用去比描边粗细
    val colors = tileColors(verdict)
    val container = if (selected) scheme.primary else colors.container
    val contentColor = if (selected) scheme.onPrimary else colors.content

    // 副标题优先显示这个班绑的 WiFi 名，和主页格子完全一致 —— 一致不是为了好看，
    // 是为了"在哪儿看都是同一个答案"：现场在两个地方看到不同的东西，第一反应是
    // 其中一处坏了。有异常时让位给异常文字。
    // 规则和状态文字都在 [TileLabeling] 里，主页和状态图用的是同一份
    val subtitle = TileLabeling.subtitleOf(
        expectedSsid = expectedSsid,
        verdict = verdict,
        statusText = TileLabeling.statusTextOf(record, verdict)
    )
    val highlight = TileLabeling.highlight(verdict, expectedSsid, currentSsid)

    // 和当前连着的 WiFi 一致就用主色标出来。但选中格本身就是主色底，
    // 再用主色写字等于看不见 —— 那种情况退回 onPrimary。
    // 不做"不一致就标红"：连着别的班时 47 个格子全红，反而看不出重点
    val subtitleColor = if (highlight && !selected) {
        scheme.primary
    } else {
        contentColor.copy(alpha = 0.8f)
    }

    Box(
        Modifier
            .fillMaxWidth()
            .height(46.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(container)
            .border(
                BorderStroke(
                    if (selected) 2.dp else 1.dp,
                    if (selected) scheme.primary else scheme.outline.copy(alpha = 0.3f)
                ),
                RoundedCornerShape(10.dp)
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 4.dp)
        ) {
            Text(
                text = room.labelDisplay,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                fontSize = 10.sp,
                // 一致时加粗：SSID 一长就省略号截断，光靠颜色在小字号上不够明显
                fontWeight = if (highlight) FontWeight.Medium else FontWeight.Normal,
                color = subtitleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        // 副标题被 WiFi 名占掉之后，"已完成"就只能靠底色 + 小勾表达。
        // 主页也是这么做的，两个地方看起来才是同一套语言
        if (done) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(3.dp)
                    .size(11.dp),
                contentAlignment = Alignment.Center
            ) {
                CheckIcon(if (selected) scheme.onPrimary else scheme.primary)
            }
        }
    }
}
