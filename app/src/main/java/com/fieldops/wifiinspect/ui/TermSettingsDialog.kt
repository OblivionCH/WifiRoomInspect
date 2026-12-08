package com.fieldops.wifiinspect.ui

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fieldops.wifiinspect.data.TermAnchor
import com.fieldops.wifiinspect.data.TermWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * 教学周设置。
 *
 * 两个入口写的是同一条锚点记录（[TermAnchor]），所以这里做成两个互斥的 Tab，
 * 而不是两个独立设置项 —— 否则用户会以为"开学日期"和"当前周次"能同时生效，
 * 各自抵消成什么就说不清了。
 *
 * - **按开学日期**：最常见，一学期设一次。那天所在的周一算第 1 周
 * - **指定当前周次**：校正用。学校算"第 3 周"时自然周可能已经过了 4 周
 *   （开学第一周只上了两天），这时候说"这周是第 3 周"比改开学日期直观
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TermSettingsDialog(
    anchor: TermAnchor?,
    onSetStart: (LocalDate) -> Unit,
    onSetWeek: (Int) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val today = remember { LocalDate.now() }
    val todayWeekNo = remember(anchor, today) { TermWeek.weekNoOf(anchor, today) }

    // 默认停在「按开学日期」；已经用手动校正过的（锚点不是第 1 周）就停在「指定周次」，
    // 免得他打开一看以为设置丢了
    var byStart by remember { mutableStateOf(anchor == null || anchor.week == 1) }
    var startDate by remember {
        mutableStateOf(
            anchor?.let { runCatching { LocalDate.parse(it.startKey, TermAnchor.DATE) }.getOrNull() }
                ?: today
        )
    }
    var weekText by remember { mutableStateOf((todayWeekNo ?: 1).toString()) }
    var showDatePicker by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("教学周") },
        text = {
            // 内容比一般的确认框高（状态行 + 两个 Tab + 输入 + 说明 + 清除），
            // 小屏或大字体下会顶出去，所以给个上限再加滚动
            Column(
                Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = "设置一次，之后每周自动往后走。翻看历史周时显示的是那一周的周号。",
                    fontSize = 12.sp,
                    color = scheme.onSurfaceVariant
                )

                Spacer(Modifier.height(14.dp))

                // 当前状态：让用户先看见"现在算出来是第几周"，再决定怎么改
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("现在", fontSize = 12.sp, color = scheme.onSurfaceVariant)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = todayWeekNo?.let { "第 $it 周" }
                            ?: if (anchor == null) "未设置" else "还没开学",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (todayWeekNo == null) scheme.onSurfaceVariant else scheme.primary
                    )
                    if (anchor != null) {
                        Text(
                            text = " · 开学 ${anchor.startLabel}",
                            fontSize = 12.sp,
                            color = scheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = byStart,
                        onClick = { byStart = true },
                        label = { Text("按开学日期", fontSize = 12.sp) }
                    )
                    FilterChip(
                        selected = !byStart,
                        onClick = { byStart = false },
                        label = { Text("指定当前周次", fontSize = 12.sp) }
                    )
                }

                Spacer(Modifier.height(10.dp))

                if (byStart) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { showDatePicker = true }
                            .padding(vertical = 10.dp, horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("开学日期", fontSize = 13.sp, color = scheme.onSurfaceVariant)
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = startDate.toString(),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = scheme.primary
                        )
                        Text("  ›", fontSize = 14.sp, color = scheme.primary)
                    }
                    Text(
                        text = "选这一天，它所在的周就是第 1 周",
                        fontSize = 11.sp,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 12.dp)
                    )
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(
                            onClick = {
                                val n = (weekText.toIntOrNull() ?: 1).minus(1)
                                if (n >= 1) weekText = n.toString()
                            },
                            modifier = Modifier.height(44.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp)
                        ) { Text("−", fontSize = 18.sp) }
                        Spacer(Modifier.width(6.dp))
                        OutlinedTextField(
                            value = weekText,
                            onValueChange = { input ->
                                // 只收数字，最多两位 —— 一学期不会超过 60 周
                                val digits = input.filter { it.isDigit() }.take(2)
                                weekText = digits
                            },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            label = { Text("本周是第几周", fontSize = 12.sp) }
                        )
                        Spacer(Modifier.width(6.dp))
                        OutlinedButton(
                            onClick = {
                                val n = (weekText.toIntOrNull() ?: 0).plus(1)
                                if (n <= 60) weekText = n.toString()
                            },
                            modifier = Modifier.height(44.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp)
                        ) { Text("＋", fontSize = 18.sp) }
                    }
                    Text(
                        text = "按今天所在的那一周算，用来对齐学校的实际周次",
                        fontSize = 11.sp,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 2.dp, top = 4.dp)
                    )
                }

                if (anchor != null) {
                    Spacer(Modifier.height(6.dp))
                    TextButton(
                        onClick = onClear,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                    ) {
                        Text("清除设置", fontSize = 12.sp, color = scheme.onSurfaceVariant)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (byStart) {
                        onSetStart(startDate)
                    } else {
                        val week = weekText.toIntOrNull()
                        if (week != null && week >= 1) onSetWeek(week)
                    }
                },
                enabled = byStart || (weekText.toIntOrNull()?.let { it >= 1 } == true)
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )

    if (showDatePicker) {
        val initialMillis = remember(startDate) {
            startDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        }
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        // DatePicker 交回的是 UTC 零点毫秒，用 UTC 还原才是"用户点的那个日期"。
                        // 用系统时区还原会在东八区把它变成前一天
                        pickerState.selectedDateMillis?.let { millis ->
                            startDate = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
                        }
                        showDatePicker = false
                    }
                ) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text("取消") }
            }
        ) {
            DatePicker(state = pickerState)
        }
    }
}
