package com.fieldops.wifiinspect.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「教室 ↔ SSID」对应表的粘贴解析（1.15.0）。
 *
 * 现场拿到的表多半来自 Excel，分隔符、班号写法都不会规范化 —— 所以每条写法都钉住，
 * 匹配不上的行必须报出来（带行号）而不是悄悄跳过。
 */
class SsidTableTest {

    private val classes = listOf(
        RoomInfo("高一", "2601", "G1-01"),
        RoomInfo("高一", "2602", "G1-02"),
        RoomInfo("高二", "2501", "G2-01"),
        RoomInfo("高二", "1班", "C-01"),
        RoomInfo("高一", "1班", "C-17"),
        RoomInfo("高一", "实验班", "C-18")
    )

    @Test
    fun `空格分隔的两列_按班号编码匹配`() {
        val plan = SsidTable.plan("2601 HYZ-2501\n2602 HYZ-2502", classes)
        assertEquals(listOf("G1-01", "G1-02"), plan.entries.map { it.room.id })
        assertEquals(listOf("HYZ-2501", "HYZ-2502"), plan.entries.map { it.ssid })
        assertNull(plan.entries[0].group)
        assertTrue(plan.invalid.isEmpty())
        assertTrue(plan.unmatched.isEmpty())
    }

    @Test
    fun `Excel复制的Tab三列_第三列当楼层分组`() {
        val plan = SsidTable.plan("2601\tHYZ-2501\t3F\n2602\tHYZ-2502\t3F", classes)
        assertEquals("3F", plan.entries[0].group)
        assertEquals(2, plan.entries.size)
    }

    @Test
    fun `逗号_中文逗号_冒号_等号都认_多出来的列忽略`() {
        val text = """
            2601, HYZ-2501
            2602，HYZ-2502，3F
            2501：HYZ-2501
            C-18 = HYZ-SHIYAN 备注列
        """.trimIndent()
        val plan = SsidTable.plan(text, classes)
        assertEquals(4, plan.entries.size)
        assertEquals("G1-01", plan.entries[0].room.id)
        assertEquals("3F", plan.entries[1].group)
        assertEquals("C-18", plan.entries[3].room.id)
        assertTrue(plan.invalid.isEmpty())
    }

    @Test
    fun `年级加班号_老班号写法能匹配`() {
        val plan = SsidTable.plan("高一2602 HYZ-2602\n高二1班 HY-OLD-2", classes)
        assertEquals(2, plan.entries.size)
        assertEquals("G1-02", plan.entries[0].room.id)
        // 老清单里两个年级都有「1班」，只有带上年级才指得到高二那个（id C-01）
        assertEquals("C-01", plan.entries[1].room.id)
    }

    @Test
    fun `只写数字1班能对上两个年级_必须报歧义而不是随便挑一个`() {
        val plan = SsidTable.plan("1班 HYZ-1", classes)
        assertTrue(plan.entries.isEmpty())
        assertEquals(1, plan.invalid.size)
        assertTrue(plan.invalid[0].reason.contains("能对上 2 个班"))
        // 写完整班号或年级就能区分
        val ok = SsidTable.plan("C-01 HYZ-1", classes)
        assertEquals("C-01", ok.entries.single().room.id)
    }

    @Test
    fun `同一个班两行_取最后一行并记重复`() {
        val plan = SsidTable.plan("2601 HYZ-OLD\n2601 HYZ-NEW", classes)
        assertEquals(1, plan.entries.size)
        assertEquals("HYZ-NEW", plan.entries[0].ssid)
        assertEquals(listOf("高一 2601"), plan.duplicates)
    }

    @Test
    fun `表头行不会被吞掉_落到未匹配`() {
        val plan = SsidTable.plan("班级 SSID\n2601 HYZ-2501", classes)
        assertEquals(1, plan.entries.size)
        assertEquals(1, plan.unmatched.size)
        assertEquals(1, plan.unmatched[0].line)
        assertTrue(plan.unmatched[0].reason.contains("找不到"))
    }

    @Test
    fun `空行和注释跳过`() {
        val plan = SsidTable.plan("\n# 这是注释\n// 这行也是\n2601 HYZ-2501\n", classes)
        assertEquals(1, plan.entries.size)
        assertEquals(4, plan.entries[0].line)
        assertTrue(plan.unmatched.isEmpty())
        assertTrue(plan.invalid.isEmpty())
    }

    @Test
    fun `只有一列_SSID超长_都算无效行并带行号`() {
        val tooLong = "A".repeat(33)
        val text = "2601\n2602 $tooLong\n2501 OK"
        val plan = SsidTable.plan(text, classes)
        assertEquals(1, plan.entries.size)
        assertEquals("G2-01", plan.entries[0].room.id)
        assertEquals(listOf(1, 2), plan.invalid.map { it.line })
        assertTrue(plan.invalid[0].reason.contains("两列"))
        assertTrue(plan.invalid[1].reason.contains("33 字节"))
    }

    @Test
    fun `Tab 分列时分组和 SSID 里的空格保留_多余列忽略`() {
        val one = listOf(RoomInfo("高一", "2601", "G1-01"))
        val plan = SsidTable.plan("2601\tHYZ-01\t1号楼 301\t备注列", one)
        assertEquals("HYZ-01", plan.entries.single().ssid)
        assertEquals("1号楼 301", plan.entries.single().group)
        // Tab 里 SSID 带空格也不再被拆成两列
        val spaced = SsidTable.plan("2601\tHYZ 01\t3F", one)
        assertEquals("HYZ 01", spaced.entries.single().ssid)
        assertEquals("3F", spaced.entries.single().group)
    }

    @Test
    fun `空文本没有任何可用行`() {
        val plan = SsidTable.plan("   \n", classes)
        assertFalse(plan.hasWork)
    }
}
