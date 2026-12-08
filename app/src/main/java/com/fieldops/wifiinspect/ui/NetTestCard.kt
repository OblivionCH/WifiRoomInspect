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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.fieldops.wifiinspect.data.RoomRecord
import com.fieldops.wifiinspect.data.TermAnchor
import com.fieldops.wifiinspect.data.TermWeek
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
    /**
     * 教学周锚点，用来在「测试时间」后面补一个「第几周」。
     *
     * 这张卡片是**要进归档图的**（裁剪范围到结论那行为止），所以周次必须长在这里，
     * 而不是只在主页顶上 —— 学校翻到那张图时才知道是第几周测的。
     */
    termAnchor: TermAnchor?,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onPickClass: () -> Unit,
    onCapture: (Bitmap) -> Unit,
    onCaptureFailed: () -> Unit,
    beforeCapture: suspend () -> Unit,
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

    val shownDown = if (running) liveSpeed else (net?.downMbps ?: 0.0)
    val latencyText = if (running) "—" else net?.latencyMs?.toString() ?: "—"
    val downText = if (running) {
        if (liveSpeed > 0.0) fmt(liveSpeed) else "—"
    } else {
        net?.downMbps?.let { fmt(it) } ?: "—"
    }

    val verdict: String? = when {
        running -> null
        net == null -> null
        net.normal -> "正常"
        else -> "不正常"
    }
    val verdictColor = if (net?.normal == true) scheme.primary else scheme.error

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

                verdict != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(verdictColor)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "结论：$verdict",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                        color = verdictColor
                    )
                }

                else -> Text(
                    text = "还没测过这个班的网络",
                    fontSize = 13.sp,
                    color = scheme.onSurfaceVariant
                )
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
