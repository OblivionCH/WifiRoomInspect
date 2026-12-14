package com.fieldops.wifiinspect.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/**
 * 教学周。
 *
 * 这里守的是两个产品决定：
 * 1. 同一自然周内每天必须是同一个周号（否则日历上"这行是第几周"答不出来）
 * 2. 开学前不显示周号（显示 0 或负数比不显示更糟）
 */
class TermWeekTest {

    private val sep1 = LocalDate.of(2026, 9, 1)   // 周二
    private val dec8 = LocalDate.of(2026, 12, 8)  // 同年第 15 教学周

    @Test
    fun `按开学日期建锚点_当天和前一天都算第 1 周`() {
        val anchor = TermWeek.anchorFromTermStart(sep1)
        // 9/1 是周二，锚点存的是它所在周的周一 8/31
        assertEquals("2026-08-31", anchor.mondayKey)
        assertEquals(1, anchor.week)

        assertEquals(1, TermWeek.weekNoOf(anchor, sep1))
        assertEquals(1, TermWeek.weekNoOf(anchor, LocalDate.of(2026, 8, 31)))
        assertEquals(1, TermWeek.weekNoOf(anchor, LocalDate.of(2026, 9, 6)))  // 周日仍属第 1 周
        assertEquals(2, TermWeek.weekNoOf(anchor, LocalDate.of(2026, 9, 7)))  // 下周一
    }

    @Test
    fun `开学 9 月 1 日时 12 月 8 日是第 15 周`() {
        val anchor = TermWeek.anchorFromTermStart(sep1)
        assertEquals(15, TermWeek.weekNoOf(anchor, dec8))
        assertEquals(15, TermWeek.weekNoOf(anchor, LocalDate.of(2026, 12, 7)))
        assertEquals(15, TermWeek.weekNoOf(anchor, LocalDate.of(2026, 12, 13)))
        assertEquals(16, TermWeek.weekNoOf(anchor, LocalDate.of(2026, 12, 14)))
    }

    @Test
    fun `开学前没有周号`() {
        val anchor = TermWeek.anchorFromTermStart(sep1)
        assertNull(TermWeek.weekNoOf(anchor, LocalDate.of(2026, 8, 30)))
        assertNull(TermWeek.weekNoOf(anchor, LocalDate.of(2026, 7, 1)))
    }

    @Test
    fun `没设置锚点时不返回周号`() {
        assertNull(TermWeek.weekNoOf(null, dec8))
    }

    @Test
    fun `按当前周次校正_之后每周自动加一`() {
        val anchor = TermWeek.anchorFromCurrentWeek(3, dec8)
        assertEquals("2026-12-07", anchor.mondayKey)
        assertEquals(3, anchor.week)

        assertEquals(3, TermWeek.weekNoOf(anchor, dec8))
        assertEquals(3, TermWeek.weekNoOf(anchor, LocalDate.of(2026, 12, 13)))
        assertEquals(4, TermWeek.weekNoOf(anchor, LocalDate.of(2026, 12, 14)))
        // 往前推也要对：上一周是第 2 周
        assertEquals(2, TermWeek.weekNoOf(anchor, LocalDate.of(2026, 12, 1)))
    }

    @Test
    fun `校正和开学日期殊途同归`() {
        // 9/1 开学、今天算第 15 周 —— 两种输入描述的是同一条教学周时间线。
        // 注意锚点本身存的不是同一个值：按开学日期建的是「8/31 是第 1 周」，
        // 按当前周次建的是「12/7 是第 15 周」。所以不能直接比 mondayKey/week，
        // 要比它们**算出来的结果**是否一致。
        val byStart = TermWeek.anchorFromTermStart(sep1)
        val byWeek = TermWeek.anchorFromCurrentWeek(15, dec8)

        // 1) 从校正锚点倒推出来的开学周一，应当等于开学日期所在的周一
        val backToFirstMonday = LocalDate.parse(byWeek.mondayKey, TermAnchor.DATE)
            .minusWeeks((byWeek.week - 1).toLong())
        assertEquals(byStart.mondayKey, backToFirstMonday.toString())

        // 2) 整整一年逐日比对，两种设置算出的周号必须完全一致（开学前同为 null）
        var day = LocalDate.of(2026, 8, 31)
        val end = LocalDate.of(2027, 8, 31)
        while (day.isBefore(end)) {
            val a = TermWeek.weekNoOf(byStart, day)
            val b = TermWeek.weekNoOf(byWeek, day)
            assertEquals("$day 的周号不一致", a, b)
            day = day.plusDays(1)
        }
    }

    @Test
    fun `开学日期回显用用户输入的那天而不是周一`() {
        // 9/1（周二）开学，锚点周一是 8/31，但界面上必须显示 09-01，
        // 否则用户以为自己设错了
        val anchor = TermWeek.anchorFromTermStart(sep1)
        assertEquals("2026-09-01", anchor.startKey)
        assertEquals("09-01", anchor.startLabel)
    }

    @Test
    fun `按当前周次设置时回显退到倒推的周一`() {
        val anchor = TermWeek.anchorFromCurrentWeek(3, dec8)
        // 没有"用户输入的开学日期"，倒推 2 周 = 2026-11-23
        assertEquals("", anchor.enteredStartKey)
        assertEquals("2026-11-23", anchor.startKey)
    }

    @Test
    fun `周次校正会被夹到合法范围`() {
        assertEquals(1, TermWeek.anchorFromCurrentWeek(0, dec8).week)
        assertEquals(1, TermWeek.anchorFromCurrentWeek(-5, dec8).week)
        assertEquals(60, TermWeek.anchorFromCurrentWeek(999, dec8).week)
    }

    // ---------------------------------------------------------------- 反查

    @Test
    fun `周号能反查出那一周的周一`() {
        // 飞书同步要的：队列里只有周号，行里的「周起始日」得是那一周的周一
        val anchor = TermWeek.anchorFromTermStart(sep1)
        // 9/1 是周二，第 1 周的周一是 8/31
        assertEquals(LocalDate.of(2026, 8, 31), TermWeek.mondayOf(anchor, 1))
        assertEquals(LocalDate.of(2026, 12, 7), TermWeek.mondayOf(anchor, 15))
        // 正反两条路必须互相对上，任一边偏一周都会把数据写到隔壁行
        assertEquals(15, TermWeek.weekNoOf(anchor, dec8))
    }

    @Test
    fun `没设开学日期就反查不出来`() {
        // 宁可返回 null 让同步跳过这一周，也不要凭空猜一个日期写进表里
        assertNull(TermWeek.mondayOf(null, 1))
        assertNull(TermWeek.mondayOf(TermAnchor("不是日期", 1), 2))
    }

    @Test
    fun `学期中间设的锚点也能反查到第 1 周`() {
        // 老师在第 15 周才装上这个 App 并校正周次：第 1 周必须还能倒推出来
        val anchor = TermWeek.anchorFromCurrentWeek(15, LocalDate.of(2026, 12, 14))
        assertEquals(LocalDate.of(2026, 9, 7), TermWeek.mondayOf(anchor, 1))
    }
}
