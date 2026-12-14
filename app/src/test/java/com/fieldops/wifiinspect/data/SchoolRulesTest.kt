package com.fieldops.wifiinspect.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 学校规则（校名校验 / 编号分配 / 模板展开）。
 *
 * 这三块都**不碰磁盘**，所以能在这里直接测 —— 而它们恰恰是最容易出错的部分：
 * 编号复用了会继承别人的截图，校名没规范化会建出两所"看起来一样"的学校。
 * 磁盘那一层（复制、原子写、_trash）见《单元测试指南》里"什么测不了"。
 */
class SchoolRulesTest {

    // ---------------------------------------------------------------- 校名

    @Test
    fun `空校名和纯空白都不行`() {
        assertEquals("请填学校名", SchoolRules.checkName("", emptyList()))
        assertEquals("请填学校名", SchoolRules.checkName("   ", emptyList()))
        assertEquals("请填学校名", SchoolRules.checkName("\u3000\u3000", emptyList()))
    }

    @Test
    fun `太长和带换行的校名都不行`() {
        val tooLong = "学".repeat(SchoolRules.MAX_NAME_LENGTH + 1)
        assertNotNull(SchoolRules.checkName(tooLong, emptyList()))
        assertNotNull(SchoolRules.checkName("第一\n中学", emptyList()))
        assertNotNull(SchoolRules.checkName("第一\t中学", emptyList()))

        // 刚好到上限要能过
        val atLimit = "学".repeat(SchoolRules.MAX_NAME_LENGTH)
        assertNull(SchoolRules.checkName(atLimit, emptyList()))
    }

    @Test
    fun `同名学校会被挡住`() {
        val existing = listOf("弘益高级中学", "附属初中")
        assertNotNull(SchoolRules.checkName("弘益高级中学", existing))
    }

    @Test
    fun `空格差异也算同名`() {
        // 复制粘贴多一个空格，界面上两张卡片看起来一模一样 —— 必须当成同一所
        val existing = listOf("弘益 高级中学")
        assertNotNull(SchoolRules.checkName("  弘益  高级中学 ", existing))
        // 一个带空格一个不带，在老师眼里也是同一所
        assertNotNull(SchoolRules.checkName("弘益高级中学", listOf("弘益　高级中学")))
        assertNotNull(SchoolRules.checkName("Hongyi High", listOf("hongyi  high")))
    }

    @Test
    fun `改名时不会和自己的原名冲突`() {
        // 不加 self 的话，「把名字改成原来那样」会被自己挡住，用户会以为输入框失灵
        assertNull(
            SchoolRules.checkName("弘益高级中学", listOf("弘益高级中学"), self = "弘益高级中学")
        )
        // 但换成别人的名字仍然要挡
        assertNotNull(
            SchoolRules.checkName("附属初中", listOf("弘益高级中学", "附属初中"), self = "弘益高级中学")
        )
    }

    @Test
    fun `校名的规范化`() {
        assertEquals("弘益 高级中学", SchoolRules.normalizeName("  弘益   高级中学  "))
        assertEquals("弘益 高级中学", SchoolRules.normalizeName("弘益\u3000高级中学"))
    }

    // ---------------------------------------------------------------- 编号

    @Test
    fun `编号从 s1 开始递增`() {
        assertEquals("s1", SchoolRules.nextId(emptyList()))
        assertEquals("s2", SchoolRules.nextId(listOf("s1")))
        assertEquals("s4", SchoolRules.nextId(listOf("s1", "s3")))
    }

    @Test
    fun `删掉中间那所也不会复用编号`() {
        // 剩 s2 时新学校必须是 s3，不能补回 s1 —— 复用会继承 s1 目录里
        // 已经归档的截图（"新建的学校一进去全是别人的数据"）
        assertEquals("s3", SchoolRules.nextId(listOf("s2")))
        assertEquals("s100", SchoolRules.nextId(listOf("s99", "s2")))
        assertEquals("s100", SchoolRules.nextId(listOf("s99")))
    }

    @Test
    fun `乱七八遭的值不影响编号`() {
        assertEquals("s1", SchoolRules.nextId(listOf("", "abc", "_trash", "s")))
        assertEquals("s3", SchoolRules.nextId(listOf("s2", "notes.txt", "s2-1733567890")))
    }

    @Test
    fun `编号格式校验`() {
        assertTrue(SchoolRules.isValidId("s1"))
        assertTrue(SchoolRules.isValidId("s12"))
        assertFalse(SchoolRules.isValidId("s"))
        assertFalse(SchoolRules.isValidId("1"))
        assertFalse(SchoolRules.isValidId("_trash"))
        assertFalse(SchoolRules.isValidId("S1"))
        // 带空格要宽容一点：注册表是文本文件，手工改过很容易多一个空格
        assertTrue(SchoolRules.isValidId(" s2 "))
    }

    // ---------------------------------------------------------------- 模板

    @Test
    fun `高中模板是三个年级各十六个班`() {
        val plans = SchoolRules.gradesOf(SchoolTemplate.SENIOR)
        assertEquals(listOf("高一", "高二", "高三"), plans.map { it.name })
        assertEquals(listOf(16, 16, 16), plans.map { it.count })
        assertEquals(listOf("G1", "G2", "G3"), plans.map { it.prefix })
    }

    @Test
    fun `小学模板是六个年级各六个班`() {
        val plans = SchoolRules.gradesOf(SchoolTemplate.PRIMARY)
        assertEquals(6, plans.size)
        assertEquals("一年级", plans.first().name)
        assertEquals("六年级", plans.last().name)
        assertTrue(plans.all { it.count == 6 })
        // 前缀不能和高中/初中的撞：撞了之后两所学校的班级 id 一模一样，
        // 排查时根本分不清是哪个学段的「P1-01」
        assertEquals(plans.map { it.prefix }.distinct().size, plans.size)
    }

    @Test
    fun `每个模板都能铺出至少一个班`() {
        // 空清单在本 App 里是个死状态：界面按年级分组，没有年级就没有「＋」可点，
        // 用户会卡在"添加不了班级"的列表页上
        SchoolTemplate.entries.forEach { template ->
            val plans = SchoolRules.gradesOf(template)
            assertTrue("${template.key} 没有年级", plans.isNotEmpty())
            plans.forEach { plan ->
                assertTrue("${plan.name} 没有班", plan.count >= 1)
                assertTrue("${plan.name} 年级名为空", plan.name.isNotBlank())
                assertTrue("${plan.prefix} 前缀为空", plan.prefix.isNotBlank())
            }
        }
    }

    @Test
    fun `未知模板 key 退回高中`() {
        assertEquals(SchoolTemplate.SENIOR, SchoolTemplate.of("legacy"))
        assertEquals(SchoolTemplate.SENIOR, SchoolTemplate.of(null))
        assertEquals(SchoolTemplate.SENIOR, SchoolTemplate.of("  "))
        assertEquals(SchoolTemplate.JUNIOR, SchoolTemplate.of("JUNIOR"))
        assertEquals(SchoolTemplate.PRIMARY, SchoolTemplate.of("primary"))
    }
}
