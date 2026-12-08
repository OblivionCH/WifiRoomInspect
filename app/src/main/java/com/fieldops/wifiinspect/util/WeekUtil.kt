package com.fieldops.wifiinspect.util

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.WeekFields
import java.util.Locale

/**
 * 周期（天 / 周）工具。**所有关于"哪天属于哪一周"的算法都在这里**，
 * 别处不许再写一套 —— 两套 ISO 周算法一旦漂移，聚合就会把数据算到隔壁周去。
 *
 * 术语：
 * - **天 key**：`2026-12-08`，落盘目录名，也是归档文件名前缀。**只有它是可写的**
 * - **周 key**：`2026-W50`，ISO 周（周一到周日），界面上的显示单位。它是投影，
 *   由 [com.fieldops.wifiinspect.data.PeriodAggregator] 从 7 个天目录聚合出来
 */
object WeekUtil {

    /** 手动指定周次；设为非空值即覆盖自动计算。 */
    @Volatile
    private var overrideWeek: String? = null

    fun setWeekOverride(week: String?) {
        overrideWeek = week?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun hasOverride(): Boolean = overrideWeek != null

    private val ISO: WeekFields = WeekFields.ISO
    private val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US)

    /** 当前周次，例如 2026-W50。界面上的显示单位。 */
    fun currentWeekKey(date: LocalDate = LocalDate.now()): String =
        overrideWeek ?: weekKeyOf(date)

    /** 归档文件名用、落盘目录用的日期，例如 2026-12-01。 */
    fun currentDateKey(date: LocalDate = LocalDate.now()): String = date.format(DATE)

    /** 某个自然日属于哪一 ISO 周。 */
    fun weekKeyOf(date: LocalDate): String {
        val year = date.get(ISO.weekBasedYear())
        val week = date.get(ISO.weekOfWeekBasedYear())
        return String.format(Locale.US, "%d-W%02d", year, week)
    }

    /** 这一天所在周的周一。ISO 周从周一开始，所以 `dayOfWeek - 1` 就是要减的天数。 */
    fun mondayOf(date: LocalDate): LocalDate = date.minusDays((date.dayOfWeek.value - 1).toLong())

    /**
     * 某一 ISO 周的周一。
     *
     * 起点从 1 月 4 日算：ISO 8601 规定"第 1 周是包含 1 月 4 日的那一周"，
     * 所以 1 月 4 日必然在第 1 周，它的周一就是第 1 周的周一。
     * 比 `with(weekOfWeekBasedYear())` 稳 —— 后者在跨年那几周容易偏。
     */
    fun startOfWeek(weekKey: String): LocalDate? {
        val (year, week) = parseWeek(weekKey) ?: return null
        return mondayOf(LocalDate.of(year, 1, 4)).plusWeeks((week - 1).toLong())
    }

    /** 解析 `2026-W50` → (2026, 50)。格式不对返回 null。 */
    fun parseWeek(weekKey: String): Pair<Int, Int>? {
        val parts = weekKey.split("-W")
        if (parts.size != 2) return null
        val year = parts[0].toIntOrNull() ?: return null
        val week = parts[1].toIntOrNull() ?: return null
        if (week !in 1..53) return null
        return year to week
    }

    /**
     * 某一 ISO 周包含的 7 天，周一到周日，形如 `2026-12-07`。
     *
     * 直接复用 [startOfWeek]，**别再写第二套** —— 两套 ISO 周算法一旦漂移，
     * 聚合就会把数据算到隔壁周去，而且是静默的。
     */
    fun daysOfWeek(weekKey: String): List<String> {
        val monday = startOfWeek(weekKey) ?: return emptyList()
        return (0 until 7).map { monday.plusDays(it.toLong()).format(DATE) }
    }
}
