package com.fieldops.wifiinspect.util

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.WeekFields
import java.util.Locale

/**
 * 周次工具。
 *
 * 当前版本按 ISO 周（周一到周日）自动计算周次，形如 2026-W49。
 * 后续要加「周次选择」功能时，只需把 [OVERRIDE_WEEK] 换成可配置项，
 * 或在 UI 里调用 [setWeekOverride] 即可，其它代码不用动。
 */
object WeekUtil {

    /** 手动指定周次；设为非空值即覆盖自动计算（方便补录上周数据）。 */
    @Volatile
    private var overrideWeek: String? = null

    fun setWeekOverride(week: String?) {
        overrideWeek = week?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun hasOverride(): Boolean = overrideWeek != null

    private val ISO: WeekFields = WeekFields.ISO
    private val DATE_KEY: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US)

    /** 当前周次，例如 2026-W49。只作落盘目录名，界面上一律显示日期。 */
    fun currentWeekKey(date: LocalDate = LocalDate.now()): String {
        overrideWeek?.let { return it }
        val year = date.get(ISO.weekBasedYear())
        val week = date.get(ISO.weekOfWeekBasedYear())
        return String.format(Locale.US, "%d-W%02d", year, week)
    }

    /** 归档文件名用的日期，例如 2026-12-01。导出 zip 也用它命名。 */
    fun currentDateKey(date: LocalDate = LocalDate.now()): String = date.format(DATE_KEY)
}
