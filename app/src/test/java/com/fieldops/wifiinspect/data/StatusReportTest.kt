package com.fieldops.wifiinspect.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 状态图里"写什么字"和"文件叫什么"。
 *
 * 这两块是这张图里唯一能在 JVM 上验的部分 —— 真正的渲染（Compose 离屏出图）碰不到
 * `android.*`，只能真机看。但也正因为图是发给**微信群**的、要脱离 App 独立成立，
 * 文案和文件名值得单独钉住：错一个字，群里就会问"还差的是哪个班"。
 */
class StatusReportTest {

    private fun room(grade: String, label: String, id: String) = RoomInfo(grade, label, id)

    // ---------------------------------------------------------------- 文件名

    @Test
    fun `有教学周时文件名带周号`() {
        assertEquals(
            "弘益高级中学_第15周_状态_2026-12-12.png",
            StatusReport.fileName("弘益高级中学", 15, "2026-12-12")
        )
    }

    @Test
    fun `没设教学周就不带周号，不要填个假周号`() {
        // 学校看到「第0周」只会以为算错了，宁可不说
        assertEquals(
            "弘益高级中学_状态_2026-12-12.png",
            StatusReport.fileName("弘益高级中学", null, "2026-12-12")
        )
        assertEquals(
            "弘益高级中学_状态_2026-12-12.png",
            StatusReport.fileName("弘益高级中学", 0, "2026-12-12")
        )
    }

    @Test
    fun `校名里的斜杠会被替换，否则拼出子目录导致写盘失败`() {
        assertEquals(
            "高一-高二校区_状态_2026-12-12.png",
            StatusReport.fileName("高一/高二校区", null, "2026-12-12")
        )
    }

    @Test
    fun `校名为空时用兜底名，绝不生成只有后缀的文件`() {
        assertEquals("学校_状态_2026-12-12.png", StatusReport.fileName("   ", null, "2026-12-12"))
        assertEquals("学校_状态_2026-12-12.png", StatusReport.fileName("///", null, "2026-12-12"))
    }

    @Test
    fun `文件名片段的清洗规则`() {
        assertNull(FileNames.part(null))
        assertNull(FileNames.part(""))
        assertNull(FileNames.part(" ... "))
        // 中文必须留住：这是给人看的文件名
        assertEquals("弘益高级中学", FileNames.part(" 弘益高级中学 "))
        // 控制字符（换行、制表）不能让文件名变形
        assertEquals("第一-中学", FileNames.part("第一\n中学"))
        assertEquals("a-b", FileNames.part("a:b"))
    }

    // ---------------------------------------------------------------- 未完成清单

    @Test
    fun `未完成按当前清单过滤，历史残留的班级不算在内`() {
        val classes = listOf(room("高一", "1班", "G1-01"), room("高一", "2班", "G1-02"))
        val undone = StatusReport.undone(classes, doneIds = setOf("G1-01"))
        assertEquals(listOf("G1-02"), undone.map { it.id })
    }

    @Test
    fun `全部完成时说齐了，不说差谁`() {
        assertEquals("全部完成", StatusReport.undoneText(emptyList()))
        // 可以换文案
        assertEquals("48 个班都齐了", StatusReport.undoneText(emptyList(), "48 个班都齐了"))
    }

    @Test
    fun `少数没完成就逐个列全名`() {
        // 用 fullName（「高一 1 班」）而不是「1 班」：三个年级都有 1 班，
        // 群里只说「1 班」等于没说
        val undone = listOf(room("高一", "1班", "G1-01"), room("高三", "2班", "G3-02"))
        assertEquals(
            "未完成 2 个：高一 1 班、高三 2 班",
            StatusReport.undoneText(undone)
        )
    }

    @Test
    fun `超过上限只列前几个，剩下一句带过`() {
        val undone = (1..12).map { room("高一", "${it}班", "G1-%02d".format(it)) }
        val text = StatusReport.undoneText(undone)
        assertTrue(text.startsWith("未完成 12 个："))
        assertTrue(text.endsWith(" 等"))
        // 前 8 个列出来，第 9 个往后不列（列满 12 个会把图变成一堵墙）
        assertTrue(text.contains("高一 8 班"))
        assertFalse(text.contains("高一 9 班"))
    }

    // ---------------------------------------------------------------- 时间戳

    @Test
    fun `生成时间戳的格式`() {
        val text = StatusReport.stamp(1_798_000_000_000L)
        assertTrue("时间戳格式不对：$text", Regex("""\d{4}-\d{2}-\d{2} \d{2}:\d{2}""").matches(text))
    }
}
