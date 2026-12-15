package com.fieldops.wifiinspect.ui

import android.graphics.Bitmap
import android.view.View
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fieldops.wifiinspect.data.ProbeStage
import com.fieldops.wifiinspect.data.RoomInfo
import com.fieldops.wifiinspect.data.RoomMarks
import com.fieldops.wifiinspect.data.RoomRecord
import com.fieldops.wifiinspect.data.RoomVerdict
import com.fieldops.wifiinspect.data.RoomVerdicts
import com.fieldops.wifiinspect.data.TermAnchor
import com.fieldops.wifiinspect.data.TermWeek
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 网络测试卡片。
 *
 * 外壳用 [SectionCard]，和「网络连接」「已归档」保持同一套标题字号与内边距。
 *
 * 截图不是整屏，也不是整张卡片，而是「标题行（含班级·日期）+ 两项数值 +
 * 大数字 + 结论」这一块，**按钮不在里面**：用 [onGloballyPositioned] 记下
 * 卡片左上角与结论行的底边，截图时先把整个 View 画成 Bitmap 再按合并后的
 * 范围裁。归档出去只有数据，没有「重试 / 截图归档」这两个按钮。
 *
 * 1.11.3 起这里同时是「本周结论」唯一的落点：原来单独一张卡的八档结论 /
 * 附加标记 / 信号强度，现在就是下面那一行结论，会一起进归档图。所以卡片
 * 上不再有第二处写着「正常 / 不正常」—— 两处说法不一致时没人知道信哪句。
 * 「标记：连不上 WiFi（没信号）」仍然留着，但挪到按钮下面（不进截图）。
 *
 * 表盘只在测试过程中出现 —— 它是个动画，不是常驻控件。点「开始测试」时
 * 向下展开，测完收起，卡片恢复成紧凑的两行数据。
 */
@Composable
fun NetTestCard(
    room: RoomInfo,
    schoolName: String,
    record: RoomRecord?,
    running: Boolean,
    stage: ProbeStage?,
    liveSpeed: Double,
    ssid: String?,
    /** 本班登记的 SSID，用来判断「串网」和「未登记WiFi」，不显示在卡片上。 */
    expectedSsid: String?,
    /**
     * 当前连着的 SSID，只用来判串网。翻历史周时调用方要传 null ——
     * 拿今天连的网去判上周有没有串网，只会得出错误结论。
     */
    currentSsid: String?,
    /**
     * 教学周锚点，用来在「测试时间」后面补一个「第几周」。
     *
     * 这张卡片是**要进归档图的**（裁剪范围到结论那行为止），所以周次必须长在这里，
     * 而不是只在主页顶上 —— 学校翻到那张图时才知道是第几周测的。
     */
    termAnchor: TermAnchor?,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onToggleNoSignal: () -> Unit,
    onPickClass: () -> Unit,
    onCapture: (Bitmap) -> Unit,
    onCaptureFailed: () -> Unit,
    beforeCapture: suspend () -> Unit,
    /** 1.14.0：自动测速完成后由 ViewModel 挂上的「请截一张并归档」请求。 */
    autoArchive: Boolean,
    onAutoArchiveHandled: () -> Unit,
    // modifier 必须是第一个带默认值的参数，否则 Compose 的 lint 会警告
    // （调用点全都用命名参数，挪位置不影响可读性）
    modifier: Modifier = Modifier,
    /** 历史周只读：按钮整排不画，避免"点了没反应"。见 `InspectionUiState.isCurrentWeek`。 */
    readOnly: Boolean = false
) {
    val scheme = MaterialTheme.colorScheme
    val net = record?.net
    val scope = rememberCoroutineScope()
    val view = LocalView.current

    // 截图范围 = 卡片左上角 → 数据区底部，也就是「标题行（含班级·日期）+ 指标 +
    // 大数字 + 结论」，**不含下面那排按钮**。
    // 以前直接把整块 SectionCard 的范围拿去裁，按钮在里面，归档图里就带着
    // 「重试 / 截图归档」，发给别人像张没截干净的屏。
    // 两个范围都跟着布局走，滚动、旋转、字体缩放都会自动更新。
    var cardRect by remember { mutableStateOf<Rect?>(null) }
    var dataRect by remember { mutableStateOf<Rect?>(null) }
    val bottomPadPx = with(LocalDensity.current) { 8.dp.toPx() }
    val captureRect = remember(cardRect, dataRect, bottomPadPx) {
        val card = cardRect
        val data = dataRect
        if (card == null || data == null) {
            card
        } else {
            // 底部多留 8dp，否则结论那行会紧贴图片下边缘
            Rect(card.left, card.top, card.right, minOf(data.bottom + bottomPadPx, card.bottom))
        }
    }

    // 自动归档时滚动 / 布局变化会让 captureRect 更新，协程里要读最新的那份
    val latestCaptureRect by rememberUpdatedState(captureRect)

    // 自动归档（1.14.0）：进班自动测速完成后，ViewModel 把请求挂过来，这里走和
    // 手动点「截图归档」完全相同的截法，截完（或失败）立刻清掉请求，保证只截一次
    LaunchedEffect(autoArchive, net != null, running, readOnly) {
        if (!autoArchive || net == null || running || readOnly) return@LaunchedEffect
        // 表盘收起动画 220ms + 布局稳定，等一会儿再量坐标，否则可能截到半截表盘
        delay(350)
        beforeCapture()
        val bitmap = captureRegion(view, latestCaptureRect)
        onAutoArchiveHandled()
        if (bitmap != null) onCapture(bitmap) else onCaptureFailed()
    }

    val shownDown = if (running) liveSpeed else (net?.downMbps ?: 0.0)
    val latencyText = if (running) "—" else net?.latencyMs?.toString() ?: "—"
    val downText = if (running) {
        if (liveSpeed > 0.0) fmt(liveSpeed) else "—"
    } else {
        net?.downMbps?.let { fmt(it) } ?: "—"
    }

    // 八档结论：和首页格子、飞书表格共用同一份规则（RoomVerdicts.of），
    // 不是这里自己判的「正常 / 不正常」。人工标记、归档截图、串网都会参与。
    val verdict = RoomVerdicts.of(record, expectedSsid, currentSsid)
    val flags = RoomVerdicts.flags(record, expectedSsid)
    val marked = record?.mark == RoomMarks.NO_SIGNAL
    val verdictColor = when (verdict.severity) {
        // 颜色只表达「要不要现在去现场」，红 / 次色 / 主色 / 灰四档
        RoomVerdict.Severity.CRITICAL -> scheme.error
        RoomVerdict.Severity.WARNING -> scheme.secondary
        RoomVerdict.Severity.OK -> scheme.primary
        RoomVerdict.Severity.PENDING -> scheme.onSurfaceVariant
    }

    SectionCard(
        title = "网络测试",
        modifier = modifier.onGloballyPositioned { cardRect = it.boundsInWindow() },
        trailing = {
            // 学校 · 班级。日期不在这里 —— 下面「测试时间」已经是完整日期时间了，
            // 两处都写是重复。学校名放这一行是为了让归档截图自己说明「哪个学校」，
            // 而且标题行本来就在裁剪范围内，不额外占高度。
            // 点它可以弹班级选择（不加 ▾ 之类的角标，那是要进归档图的）
            Text(
                text = if (schoolName.isBlank()) room.fullName else "$schoolName · ${room.fullName}",
                fontSize = 12.sp,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onPickClass)
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            )
        }
    ) {
        // 两项指标
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(scheme.surfaceVariant.copy(alpha = 0.35f))
                .padding(vertical = 10.dp)
        ) {
            MetricCell(
                label = "网络延时",
                value = latencyText,
                unit = "ms",
                divider = true
            ) { SignalIcon(scheme.primary) }

            MetricCell(
                label = "下载速度",
                value = downText,
                unit = "Mbps",
                divider = false
            ) { ArrowIcon(color = scheme.secondary) }
        }

        // 表盘：只在测试进行中出现，展开 / 收起都带动画
        AnimatedVisibility(
            visible = running,
            enter = expandVertically(animationSpec = tween(260)) +
                fadeIn(animationSpec = tween(220)),
            exit = shrinkVertically(animationSpec = tween(220)) +
                fadeOut(animationSpec = tween(160))
        ) {
            SpeedGauge(
                value = shownDown,
                active = running,
                maxValue = gaugeMax(shownDown),
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp)
            )
        }

        // 大数字
        Column(
            Modifier.fillMaxWidth().padding(top = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = if (running || net != null) fmt(shownDown) else "--",
                    fontSize = 40.sp,
                    fontWeight = FontWeight.Medium,
                    color = scheme.onSurface,
                    lineHeight = 42.sp
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Mbps",
                    fontSize = 16.sp,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
            }
            Spacer(Modifier.height(4.dp))
            // 读不到名字就整行不画 —— 留一句「未读取网络名」既占地方，又会让
            // 归档图里多一行读不出信息的噪声。网络名有才显示
            if (ssid != null) {
                Text(
                    text = "WLAN / $ssid",
                    fontSize = 12.sp,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
            }
            // 测试时间取落盘的 testedAt，不是"现在几点" —— 截图可能是几天后
            // 才点归档的，显示当前时间就成了假证据。教学周同理：按 **testedAt 那天**
            // 算，不是按今天、也不是按正在看的那一周
            val testedAt = net?.testedAt?.takeIf { it > 0L }
            val testedWeekNo = remember(testedAt, termAnchor) {
                testedAt?.let { TermWeek.weekNoOf(termAnchor, millisToLocalDate(it)) }
            }
            Text(
                text = when {
                    running -> "测试时间 测量中…"
                    testedAt != null -> buildString {
                        append("测试时间 ${formatStamp(testedAt)}")
                        testedWeekNo?.let { append(" · 第 $it 周") }
                    }
                    else -> "测试时间 ——"
                },
                fontSize = 12.sp,
                color = scheme.onSurfaceVariant.copy(alpha = 0.8f),
                maxLines = 1
            )
        }

        Spacer(Modifier.height(10.dp))

        // 结论 / 进行中提示。它同时也是数据区的最后一行 —— 截图的下边界取这里
        Box(
            Modifier
                .fillMaxWidth()
                .onGloballyPositioned { dataRect = it.boundsInWindow() },
            contentAlignment = Alignment.Center
        ) {
            when {
                running -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 1.8.dp,
                        color = scheme.primary
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stage?.label ?: "测试中…",
                        fontSize = 13.sp,
                        color = scheme.onSurfaceVariant
                    )
                }

                // 什么都没做过：不给「结论：未测」这种像状态的字样，直白说没测过
                verdict == RoomVerdict.NOT_TESTED -> Text(
                    text = "还没测过这个班的网络",
                    fontSize = 13.sp,
                    color = scheme.onSurfaceVariant
                )

                else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(verdictColor)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "结论：${verdict.label}",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Medium,
                            color = verdictColor
                        )
                    }
                    // 第二行：附加标记 + 信号强度。都没有就整行不画，不占高度
                    val rssi = record?.net?.rssi
                    if (flags.isNotEmpty() || rssi != null) {
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            flags.forEach { flag ->
                                Text(
                                    text = flag.label,
                                    fontSize = 11.sp,
                                    color = scheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .padding(end = 6.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(scheme.surfaceVariant)
                                        .padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                            if (rssi != null) {
                                Text(
                                    text = "$rssi dBm",
                                    fontSize = 11.sp,
                                    color = scheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    // 第三行：该查什么。正常的时候不写 —— 截图里多一句「三项都达标」没信息量
                    verdictHint(verdict)?.let { hint ->
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = hint,
                            fontSize = 12.sp,
                            color = scheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // 按钮：不在截图范围里（裁剪下边界停在上面结论那一行）。
        // 历史周整排不画：测出来的不是当时的网络，截图归档也没意义，
        // 留着按钮只会让人点一下、等到 Snackbar 才被告知"只读"
        if (readOnly) {
            Text(
                text = "历史记录 · 不能再测或归档",
                fontSize = 12.sp,
                color = scheme.onSurfaceVariant.copy(alpha = 0.75f),
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center
            )
        } else when {
            // 测速最坏要 20 秒（延时 4.5 + 204 三次 + 下载 10），现场等不了，得能中断
            running -> OutlinedButton(
                onClick = onCancel,
                modifier = Modifier.fillMaxWidth().height(42.dp)
            ) {
                Text("取消测试", fontSize = 14.sp)
            }

            net == null -> Button(
                onClick = onStart,
                modifier = Modifier.fillMaxWidth().height(42.dp)
            ) {
                Text("开始测试", fontSize = 15.sp, fontWeight = FontWeight.Medium)
            }

            else -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onStart,
                    modifier = Modifier.weight(1f).height(42.dp)
                ) {
                    Text("重试", fontSize = 14.sp)
                }
                Button(
                    onClick = {
                        scope.launch {
                            // 先把卡片滚进可视区再截，否则可能截到半截
                            beforeCapture()
                            val bitmap = captureRegion(view, captureRect)
                            if (bitmap != null) onCapture(bitmap) else onCaptureFailed()
                        }
                    },
                    modifier = Modifier.weight(1f).height(42.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = scheme.primary,
                        contentColor = scheme.onPrimary
                    )
                ) {
                    Text("截图归档", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
            }
        }

        // 「无信号」标记入口。它是测速**写不出来**的唯一一件事：手机连不上这个班
        // 的 AP 时测试根本开不了，那一周在数据里跟"还没测"一模一样。
        // 放在按钮下面、不进截图（裁剪下边界停在上面结论那一行）；测着的时候不画，
        // 免得和「取消测试」两个动作打架 —— 测出结果时标记本来就会被自动撤掉。
        if (!readOnly && !running) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = if (marked) "取消「无信号」标记" else "连不上 WiFi？标记为无信号",
                fontSize = 12.sp,
                color = if (marked) scheme.primary else scheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onToggleNoSignal)
                    .padding(vertical = 10.dp)
            )
        }
    }
}

// ------------------------------------------------------------------ 两列指标

@Composable
private fun RowScope.MetricCell(
    label: String,
    value: String,
    unit: String,
    divider: Boolean,
    icon: @Composable () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.weight(1f),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            Modifier.weight(1f),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                icon()
                Spacer(Modifier.width(4.dp))
                Text(
                    text = label,
                    fontSize = 12.sp,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = value,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Medium,
                    color = scheme.onSurface,
                    textAlign = TextAlign.Center,
                    maxLines = 1
                )
                Spacer(Modifier.width(3.dp))
                Text(
                    text = unit,
                    fontSize = 11.sp,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 2.dp)
                )
            }
        }
        if (divider) {
            Box(
                Modifier
                    .width(1.dp)
                    .height(30.dp)
                    .background(scheme.outline.copy(alpha = 0.18f))
            )
        }
    }
}

// ------------------------------------------------------------------ 小图标

/** 三根递增竖条，表示信号强度。 */
@Composable
private fun SignalIcon(color: Color) {
    Canvas(Modifier.size(12.dp)) {
        val barW = size.width * 0.17f
        val gap = size.width * 0.16f
        val heights = listOf(0.45f, 0.72f, 1f)
        heights.forEachIndexed { index, h ->
            drawRoundRect(
                color = color,
                topLeft = Offset(index * (barW + gap), size.height * (1f - h)),
                size = Size(barW, size.height * h),
                cornerRadius = CornerRadius(barW / 2f)
            )
        }
    }
}

/** 向下的箭头，表示下载。 */
@Composable
private fun ArrowIcon(color: Color) {
    Canvas(Modifier.size(12.dp)) {
        val stroke = size.width * 0.15f
        val cx = size.width / 2f
        val head = size.width * 0.30f

        drawLine(color, Offset(cx, 0f), Offset(cx, size.height - head * 0.4f), stroke, StrokeCap.Round)
        drawLine(
            color,
            Offset(cx - head, size.height - head),
            Offset(cx, size.height - head * 0.35f),
            stroke,
            StrokeCap.Round
        )
        drawLine(
            color,
            Offset(cx + head, size.height - head),
            Offset(cx, size.height - head * 0.35f),
            stroke,
            StrokeCap.Round
        )
    }
}

private fun fmt(value: Double): String = String.format(Locale.US, "%.1f", value)

/**
 * 结论下面那句「接下来看什么」。
 *
 * 只在需要动作或证据不全时出现；[RoomVerdict.OK] 和 [RoomVerdict.NOT_TESTED]
 * 返回 null —— 前者「正常」两个字已经说完了，后者卡片上直接写着"还没测过"。
 */
private fun verdictHint(verdict: RoomVerdict): String? = when (verdict) {
    RoomVerdict.NO_SIGNAL -> "已标记为连不上本班 WiFi。能测出结果时标记会自动取消。"
    RoomVerdict.NOT_TESTED -> null
    RoomVerdict.ARCHIVED_ONLY -> "有归档截图，但没有测速记录 —— 图是导进来的，不是当场测出来的。"
    RoomVerdict.TESTED_ONLY -> "测过速但没有归档截图，导出包里少一张证据。"
    RoomVerdict.OFFLINE -> "连上了 WiFi 但公网不通。先看认证页 / 端口，再看交换机和出口。"
    RoomVerdict.SSID_MISMATCH -> "当前连的不是本班该连的 AP，测出来的数据不代表这个班。回这个班重连再测。"
    RoomVerdict.SLOW -> "通了但不达标（延时 > 400ms 或下行 < 0.5Mbps）。先看信号强度，再看 AP 负载。"
    RoomVerdict.OK -> null
}

/**
 * 表盘量程跟着当前速度走。
 *
 * 以前写死 100 Mbps，实测到 108 时指针顶死在最右端，看起来像"卡住了"，
 * 而且和大数字对不上。分档而不是连续自适应，是为了让刻度不会每帧都在换 ——
 * 只有跨档时才跳一次。
 */
private fun gaugeMax(value: Double): Double = when {
    value <= 50.0 -> 50.0
    value <= 100.0 -> 100.0
    value <= 200.0 -> 200.0
    value <= 500.0 -> 500.0
    else -> 1000.0
}

/**
 * 只把 [rect] 圈出来的那一块画成 Bitmap。
 *
 * 两步走：先把整个 View 画进一张大图（[View.draw] 不需要任何授权，
 * 也不受各家 ROM 的截屏限制），再按坐标裁。坐标要减去 View 自己在
 * 窗口里的偏移 —— [boundsInWindow] 给的是窗口坐标，而 [View.draw]
 * 的绘图原点是这个 View 的左上角，两者差一个状态栏 / 导航栏的高度，
 * 不换算的话裁出来会整体偏上。
 *
 * 调用方负责在此之前把卡片滚进可视区：卡片只露出一部分时，算出来的
 * top 会是负数，被夹到 0 之后截到的是错的内容，而且不报错。
 */
private fun captureRegion(view: View, rect: Rect?): Bitmap? = runCatching {
    val w = view.width
    val h = view.height
    if (w <= 0 || h <= 0) return@runCatching null
    if (rect == null || rect.width <= 0f || rect.height <= 0f) return@runCatching null

    val location = IntArray(2)
    view.getLocationInWindow(location)

    // 先换成 View 局部坐标再做判断。rect 是窗口坐标，h 是 View 高度，
    // 两者直接比在 View 不贴窗口顶部（状态栏偏移）时会误判
    val localLeft = rect.left - location[0]
    val localTop = rect.top - location[1]
    val localRight = rect.right - location[0]
    val localBottom = rect.bottom - location[1]

    // 卡片没有完整落在可视区里就放弃，宁可让用户滚一下，也不截一张错图
    if (localTop < 0f || localBottom > h.toFloat() || localLeft < 0f || localRight > w.toFloat()) {
        return@runCatching null
    }

    val full = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    view.draw(android.graphics.Canvas(full))

    val left = localLeft.roundToInt().coerceIn(0, w - 1)
    val top = localTop.roundToInt().coerceIn(0, h - 1)
    val cropW = rect.width.roundToInt().coerceAtMost(w - left)
    val cropH = rect.height.roundToInt().coerceAtMost(h - top)
    if (cropW <= 0 || cropH <= 0) return@runCatching null

    val cropped = Bitmap.createBitmap(full, left, top, cropW, cropH)
    // 不 recycle(full)：createBitmap 的裁剪结果在某些实现下会和源图共享像素，
    // 提前回收会让后面的 PNG 压缩读到已释放的内存。10MB 交给 GC 就行
    cropped
}.getOrNull()
