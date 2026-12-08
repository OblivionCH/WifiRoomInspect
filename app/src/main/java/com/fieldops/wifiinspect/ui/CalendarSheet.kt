package com.fieldops.wifiinspect.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fieldops.wifiinspect.util.WeekUtil
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 日历弹层：选「哪一周」。
 *
 * 为什么不是 Material3 的 `DatePicker`：它不给某一天加自定义标记的能力，
 * 而"这一天有没有做过巡检"正是这个界面的全部价值。自己画一个 7 列网格，
 * 比把 DatePicker 掰弯省事。
 *
 * 为什么选的是"周"不是"天"：现场是一周跑一轮、一天跑完，周内只有一天有数据。
 * 让用户选"哪一天"有歧义（点了周三难道只看周三测的 12 个班？），选"哪一周"
 * 才对得上他要看的东西 —— 那一轮的完整 48 个班。见设计文档第六节。
 *
 * 只有**有数据的日期**和**本周**可以点。没数据的天灰掉、点不动，
 * 这样就不会出现"我点了周三，你怎么显示整周"的疑问。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CalendarSheet(
    state: InspectionUiState,
    onPickWeek: (String) -> Unit,
    onBackToCurrent: () -> Unit,
    onDismiss: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val today = remember { LocalDate.now() }
    var month by remember { mutableStateOf(YearMonth.from(today)) }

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
                    text = "选择周次",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = if (state.isCurrentWeek) "本周" else "历史记录",
                    fontSize = 12.sp,
                    color = if (state.isCurrentWeek) scheme.primary else scheme.onSurfaceVariant
                )
            }

            Spacer(Modifier.height(10.dp))

            // ---- 月份切换 ----
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = { month = month.minusMonths(1) },
                    contentPadding = PaddingValues(horizontal = 10.dp)
                ) {
                    Text("‹", fontSize = 20.sp, color = scheme.primary)
                }
                Text(
                    text = "%d 年 %d 月".format(month.year, month.monthValue),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = scheme.onSurface
                )
                TextButton(
                    onClick = { month = month.plusMonths(1) },
                    contentPadding = PaddingValues(horizontal = 10.dp)
                ) {
                    Text("›", fontSize = 20.sp, color = scheme.primary)
                }
                Spacer(Modifier.weight(1f))
                // 未来月份没有意义，但翻过去也不拦 —— 只是所有天都点不动
                if (month != YearMonth.from(today)) {
                    TextButton(
                        onClick = { month = YearMonth.from(today) },
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) {
                        Text("本月", fontSize = 12.sp)
                    }
                }
            }

            WeekdayHeader()

            Spacer(Modifier.height(2.dp))

            MonthGrid(
                month = month,
                today = today,
                todayWeek = state.todayWeek,
                daysWithData = state.daysWithData,
                onPickWeek = onPickWeek
            )

            Spacer(Modifier.height(12.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(scheme.primary)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "有记录 · 点它切到那一周",
                    fontSize = 11.sp,
                    color = scheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = "只有本周能测试和归档，历史周是只读的。",
                fontSize = 11.sp,
                color = scheme.onSurfaceVariant
            )

            Spacer(Modifier.height(14.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!state.isCurrentWeek) {
                    OutlinedButton(
                        onClick = onBackToCurrent,
                        modifier = Modifier.weight(1f).height(42.dp)
                    ) {
                        Text("回到本周", fontSize = 13.sp)
                    }
                }
                Button(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f).height(42.dp)
                ) {
                    Text("关闭", fontSize = 14.sp)
                }
            }

            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun WeekdayHeader() {
    val scheme = MaterialTheme.colorScheme
    val names = listOf("一", "二", "三", "四", "五", "六", "日")
    Row(Modifier.fillMaxWidth()) {
        names.forEach { name ->
            Box(
                Modifier.weight(1f).height(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = name,
                    fontSize = 11.sp,
                    color = scheme.onSurfaceVariant
                )
            }
        }
    }
}

/**
 * 月历网格。
 *
 * 用 `Column + Row` 而不是 `LazyVerticalGrid`：一个月最多 6 行 42 格，
 * 一眼就能画完，没必要为一个固定大小的网格引入懒加载。
 */
@Composable
private fun MonthGrid(
    month: YearMonth,
    today: LocalDate,
    todayWeek: String,
    daysWithData: Set<String>,
    onPickWeek: (String) -> Unit
) {
    val firstDay = month.atDay(1)
    // ISO：周一 = 1，周日 = 7。月初前面要空出 (dayOfWeek - 1) 格
    val leadingBlanks = firstDay.dayOfWeek.value - 1
    val totalCells = leadingBlanks + month.lengthOfMonth()
    val rows = (totalCells + 6) / 7

    Column {
        repeat(rows) { row ->
            Row(Modifier.fillMaxWidth()) {
                repeat(7) { col ->
                    val index = row * 7 + col
                    val dayNum = index - leadingBlanks + 1
                    if (dayNum in 1..month.lengthOfMonth()) {
                        val date = month.atDay(dayNum)
                        val dayKey = date.format(DATE)
                        val isCurrentWeekDay = WeekUtil.weekKeyOf(date) == todayWeek
                        val hasData = dayKey in daysWithData
                        DayCell(
                            // weight 属于 RowScope，只能在 Row 的 lambda 里给，
                            // 不能挪进 DayCell 内部
                            modifier = Modifier.weight(1f),
                            date = date,
                            hasData = hasData,
                            isCurrentWeekDay = isCurrentWeekDay,
                            isToday = date == today,
                            enabled = hasData || isCurrentWeekDay,
                            onClick = { onPickWeek(WeekUtil.weekKeyOf(date)) }
                        )
                    } else {
                        Spacer(Modifier.weight(1f).height(CELL_HEIGHT))
                    }
                }
            }
        }
    }
}

private val CELL_HEIGHT = 44.dp

@Composable
private fun DayCell(
    modifier: Modifier,
    date: LocalDate,
    hasData: Boolean,
    isCurrentWeekDay: Boolean,
    isToday: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme

    // 三种标记刻意用三种手段，互不抢占：
    // 本周 → 数字变主色；今天 → 描边；有数据 → 下方圆点
    val numberColor = when {
        !enabled -> scheme.onSurfaceVariant.copy(alpha = 0.3f)
        isCurrentWeekDay -> scheme.primary
        else -> scheme.onSurface
    }

    Box(
        modifier
            .height(CELL_HEIGHT)
            .padding(2.dp)
            .clip(RoundedCornerShape(8.dp))
            .then(
                if (isToday) {
                    Modifier.border(1.5.dp, scheme.primary, RoundedCornerShape(8.dp))
                } else {
                    Modifier
                }
            )
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = date.dayOfMonth.toString(),
                fontSize = 14.sp,
                fontWeight = if (isCurrentWeekDay || isToday) FontWeight.Bold else FontWeight.Normal,
                color = numberColor
            )
            Box(
                Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(if (hasData) scheme.primary else Color.Transparent)
            )
        }
    }
}

private val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US)
