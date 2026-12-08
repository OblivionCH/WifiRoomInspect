package com.fieldops.wifiinspect.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * ISO 周算法。
 *
 * 这套算法是周期化的地基：落盘目录按**天**、界面按**周**，两者靠它对齐。
 * 一旦算错，聚合会把数据算到隔壁周去 —— 而且是静默的，界面只显得"数据没了"。
 * 所以这里除了几个已知值，还跑了 3 年逐日的自洽性检查。
 */
class WeekUtilTest {

    // ---------------------------------------------------------------- 已知值

    @Test
    fun `周次按 ISO 8601 计算`() {
        // 2026-12-08 是周二，属于第 50 周，那周周一是 12-07
        assertEquals("2026-W50", WeekUtil.weekKeyOf(LocalDate.of(2026, 12, 8)))
        assertEquals("2026-W50", WeekUtil.weekKeyOf(LocalDate.of(2026, 12, 7)))
        assertEquals("2026-W50", WeekUtil.weekKeyOf(LocalDate.of(2026, 12, 13)))
    }

    @Test
    fun `跨年那一周按周四所在年份算`() {
        // 2026-01-01 是周四，属于 2026 年第 1 周，那周的周一落在 2025-12-29
        assertEquals("2026-W01", WeekUtil.weekKeyOf(LocalDate.of(2026, 1, 1)))
        assertEquals(LocalDate.of(2025, 12, 29), WeekUtil.startOfWeek("2026-W01"))

        // 2026 有 53 个 ISO 周，2027-01-01 仍属于 2026-W53
        assertEquals("2026-W53", WeekUtil.weekKeyOf(LocalDate.of(2027, 1, 1)))
        assertEquals(LocalDate.of(2026, 12, 28), WeekUtil.startOfWeek("2026-W53"))

        // 2027 年第 1 周从 01-04 开始（第 1 周是包含 1 月 4 日的那一周）
        assertEquals(LocalDate.of(2027, 1, 4), WeekUtil.startOfWeek("2027-W01"))
    }

    @Test
    fun `周一到周日`() {
        val monday = LocalDate.of(2026, 12, 7)
        assertEquals(monday, WeekUtil.mondayOf(monday))
        assertEquals(monday, WeekUtil.mondayOf(LocalDate.of(2026, 12, 10)))
        // 周日归上一周的周一，不是下一周
        assertEquals(monday, WeekUtil.mondayOf(LocalDate.of(2026, 12, 13)))
    }

    @Test
    fun `一周正好七天`() {
        val days = WeekUtil.daysOfWeek("2026-W50")
        assertEquals(7, days.size)
        assertEquals("2026-12-07", days.first())
        assertEquals("2026-12-13", days.last())
        assertEquals(days.size, days.toSet().size)
    }

    @Test
    fun `非法周次返回空`() {
        assertTrue(WeekUtil.daysOfWeek("2026-W99").isEmpty())
        assertTrue(WeekUtil.daysOfWeek("乱写的").isEmpty())
        assertTrue(WeekUtil.daysOfWeek("").isEmpty())
    }

    // ---------------------------------------------------------------- 自洽性

    @Test
    fun `三年逐日检查_每天都能在自己的周里找到`() {
        var date = LocalDate.of(2025, 1, 1)
        val end = LocalDate.of(2027, 12, 31)
        var checked = 0
        while (!date.isAfter(end)) {
            val key = WeekUtil.weekKeyOf(date)
            val days = WeekUtil.daysOfWeek(key)
            assertTrue("$date 的周 $key 应该包含它自己，实际 $days", date.toString() in days)
            assertEquals("$date 的周 $key 应该有 7 天", 7, days.size)

            // 往返：周一的周次必须还是它自己；这一天所在周的周一是这一周的首日
            val start = WeekUtil.startOfWeek(key)!!
            assertEquals("$key 的周一反查周次不一致", key, WeekUtil.weekKeyOf(start))
            assertEquals("$date 所在周的周一不等于首日", WeekUtil.mondayOf(date).toString(), days.first())

            date = date.plusDays(1)
            checked++
        }
        assertEquals("2025-01-01 ~ 2027-12-31 共 1095 天", 1095, checked)
    }

    @Test
    fun `日期 key 用短横线格式`() {
        assertEquals("2026-12-08", WeekUtil.currentDateKey(LocalDate.of(2026, 12, 8)))
    }
}
