package com.fieldops.wifiinspect.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 导出 zip 的文件名（1.14.0）。
 *
 * 核心要求只有一条：**同一周不管哪一天导，文件名完全一样** —— 靠它来覆盖旧包，
 * 保持下载目录里一周只有一份。名字一变就会又生成一份副本。
 */
class ExportNamingTest {

    @Test
    fun `本周和一周里其他任何一天导出_文件名相同`() {
        // 2026-12-14 是周一，2026-12-20 是周日，都属于 2026-W51
        val name = FileNames.exportZipName("弘益高级中学", 15, "2026-W51")
        assertEquals("弘益高级中学_第15周_2026-12-14至2026-12-20.zip", name)
        // 函数只吃 weekKey：同一周再怎么算都只有这一种名字
        assertEquals(name, FileNames.exportZipName("弘益高级中学", 15, "2026-W51"))
    }

    @Test
    fun `不同周的文件名不同_不会互相覆盖`() {
        val a = FileNames.exportZipName("弘益高级中学", 15, "2026-W51")
        val b = FileNames.exportZipName("弘益高级中学", 16, "2026-W52")
        assertNotEquals(a, b)
        assertTrue(b, b.contains("2026-12-21至2026-12-27"))
    }

    @Test
    fun `没设教学周就不带周次前缀_不要填假周号`() {
        assertEquals(
            "弘益高级中学_2026-12-14至2026-12-20.zip",
            FileNames.exportZipName("弘益高级中学", null, "2026-W51")
        )
        assertEquals(
            "弘益高级中学_2026-12-14至2026-12-20.zip",
            FileNames.exportZipName("弘益高级中学", 0, "2026-W51")
        )
    }

    @Test
    fun `校名里的非法字符清洗掉_校名为空就不带前缀`() {
        assertEquals(
            "弘益-中学_第15周_2026-12-14至2026-12-20.zip",
            FileNames.exportZipName("弘益/中学", 15, "2026-W51")
        )
        assertEquals(
            "第15周_2026-12-14至2026-12-20.zip",
            FileNames.exportZipName("  ", 15, "2026-W51")
        )
    }

    @Test
    fun `周次字符串解析不了时_退回原样当文件名主体`() {
        assertEquals("坏周次.zip", FileNames.exportZipName(null, null, "坏周次"))
    }
}
