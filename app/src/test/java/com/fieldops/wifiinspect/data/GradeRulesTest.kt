package com.fieldops.wifiinspect.data

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 班号编码与年级推演。
 *
 * 这块错了的后果比任何 UI bug 都大：学年边界错一天，全校 48 个班集体错一个年级，
 * 而界面上看不出任何"坏"的迹象 —— 只是所有人都被标成了高二。
 */
class GradeRulesTest {

    private val senior = listOf("高一", "高二", "高三")
    private val primary = listOf("一年级", "二年级", "三年级", "四年级", "五年级", "六年级")

    // ---------------------------------------------------------------- 解析

    @Test
    fun `四位码解析成入学年加班号`() {
        assertEquals(ClassCode(2025, 1), GradeRules.parse("2501"))
        assertEquals(ClassCode(2026, 16), GradeRules.parse("2616"))
    }

    @Test
    fun `六位码和四位码解析结果一致`() {
        assertEquals(GradeRules.parse("2501"), GradeRules.parse("202501"))
        assertEquals(GradeRules.parse("2616"), GradeRules.parse("202616"))
    }

    @Test
    fun `不是年份加序号的一律认不出来`() {
        // 「实验班」「国际部A班」这类班号本来就不编码，得靠人工年级兜底
        assertNull(GradeRules.parse("实验班"))
        assertNull(GradeRules.parse("1班"))
        assertNull(GradeRules.parse(""))
        assertNull(GradeRules.parse(null))
        // 位数不对：3 位判断不出哪两位是年份，5 位同理
        assertNull(GradeRules.parse("250"))
        assertNull(GradeRules.parse("25011"))
        // 数字但超出合理范围：0 班不存在，1899 年入学的班也不存在
        assertNull(GradeRules.parse("2500"))
        assertNull(GradeRules.parse("189901"))
    }

    @Test
    fun `拼回去和解析互为逆运算`() {
        assertEquals("2501", GradeRules.format(2025, 1))
        assertEquals("2616", GradeRules.format(2026, 16))
        val code = GradeRules.parse("2501")!!
        assertEquals("2501", code.text)
    }

    // ---------------------------------------------------------------- 学年边界

    @Test
    fun `九月是学年分界`() {
        assertEquals(2026, GradeRules.academicYearOf(LocalDate.of(2026, 9, 1)))
        // 8 月 31 日还属于上一学年：暑假里打开 App，班号不该提前滚一级
        assertEquals(2025, GradeRules.academicYearOf(LocalDate.of(2026, 8, 31)))
        assertEquals(2026, GradeRules.academicYearOf(LocalDate.of(2026, 12, 14)))
        assertEquals(2026, GradeRules.academicYearOf(LocalDate.of(2027, 1, 15)))
    }

    // ---------------------------------------------------------------- 推演

    @Test
    fun `同一批班号在不同日期落在不同年级`() {
        val code = GradeRules.parse("2501")!!
        // 2026 年 12 月：2025 级是高二
        assertEquals(GradeSlot.Named(2, "高二"), GradeRules.resolve(code, LocalDate.of(2026, 12, 14), senior))
        // 2026 年 7 月（暑假）：还是高一
        assertEquals(GradeSlot.Named(1, "高一"), GradeRules.resolve(code, LocalDate.of(2026, 7, 15), senior))
        // 2027 年 9 月：升到高三
        assertEquals(GradeSlot.Named(3, "高三"), GradeRules.resolve(code, LocalDate.of(2027, 9, 1), senior))
    }

    @Test
    fun `三个年级的编码同时在册`() {
        val day = LocalDate.of(2026, 12, 14)
        assertEquals("高二", label("2501", day))
        assertEquals("高一", label("2601", day))
        assertEquals("高三", label("2401", day))
    }

    @Test
    fun `超出学制就是已毕业`() {
        val code = GradeRules.parse("2501")!!
        // 2026 级三年制，2025 级在 2028 年 9 月满三年
        assertEquals(GradeSlot.Graduated, GradeRules.resolve(code, LocalDate.of(2028, 9, 1), senior))
        assertTrue(GradeRules.resolve(code, LocalDate.of(2027, 6, 30), senior) is GradeSlot.Named)
    }

    @Test
    fun `编码在未来是未入学`() {
        val code = GradeRules.parse("2701")!!
        // 2026 年 12 月，2027 级的班还没入学
        assertEquals(GradeSlot.NotStarted, GradeRules.resolve(code, LocalDate.of(2026, 12, 14), senior))
    }

    @Test
    fun `小学按六年来算`() {
        val code = GradeRules.parse("2101")!!
        // 2026 学年，2021 级 = 第六年
        assertEquals(
            GradeSlot.Named(6, "六年级"),
            GradeRules.resolve(code, LocalDate.of(2026, 12, 14), primary)
        )
    }

    @Test
    fun `人工年级优先于编码`() {
        // 「实验班」没有编码，只能靠清单里存的年级
        assertEquals("高一", GradeRules.gradeLabelOf("实验班", "高一", LocalDate.of(2026, 12, 14), senior))
        // 编码班号和人工年级同时存在时也听人工的 —— 迁移预览里用户可能先手工钉住一个年级
        assertEquals("高三", GradeRules.gradeLabelOf("2501", "高三", LocalDate.of(2026, 12, 14), senior))
    }

    @Test
    fun `分组名永远不会是空串`() {
        val day = LocalDate.of(2026, 12, 14)
        assertEquals(GradeRules.UNGROUPED_LABEL, GradeRules.gradeLabelOf("实验班", null, day, senior))
        assertEquals(GradeRules.UNGROUPED_LABEL, GradeRules.gradeLabelOf("", "  ", day, senior))
        assertEquals(GradeRules.GRADUATED_LABEL, GradeRules.gradeLabelOf("2401", null, LocalDate.of(2029, 9, 1), senior))
        assertEquals(GradeRules.NOT_STARTED_LABEL, GradeRules.gradeLabelOf("2901", null, day, senior))
    }

    // ---------------------------------------------------------------- 年级名

    @Test
    fun `年级名规范化把多余空白全角空格压成一个`() {
        assertEquals("高一", GradeRules.normalizeGradeName("  高一  "))
        assertEquals("高 一", GradeRules.normalizeGradeName("高\u3000 一"))
        assertEquals("国际部 A 班", GradeRules.normalizeGradeName(" 国际部\t A   班 "))
    }

    @Test
    fun `年级名不能为空也不能超长`() {
        assertEquals("请填年级名", GradeRules.checkGradeName("   ", emptyList()))
        // 12 个字正好，13 个字不行
        val ok = "一".repeat(GradeRules.MAX_GRADE_NAME_LENGTH)
        assertNull(GradeRules.checkGradeName(ok, emptyList()))
        assertTrue(
            GradeRules.checkGradeName(ok + "二", emptyList())!!.contains("最多")
        )
    }

    @Test
    fun `年级名不能有换行和制表符`() {
        // 控制字符要在规范化之前挡：不然 "高一\t" 会被压成空格变成合法的「高一」
        assertTrue(GradeRules.checkGradeName("高\n一", emptyList())!!.contains("换行"))
        assertTrue(GradeRules.checkGradeName("高\t一", emptyList())!!.contains("换行"))
    }

    @Test
    fun `系统分组名不能拿来当年级名`() {
        assertEquals(
            "「已毕业」是系统分组用的名字，换一个",
            GradeRules.checkGradeName("已毕业", emptyList())
        )
        assertTrue(GradeRules.checkGradeName("未入学", listOf("高一"))!!.contains("系统分组"))
        assertTrue(GradeRules.checkGradeName("未分组", listOf("高一"))!!.contains("系统分组"))
    }

    @Test
    fun `年级名不能重名但改成自己不算`() {
        val existing = listOf("高一", "高二")
        assertEquals("已经有「高一」这个年级了", GradeRules.checkGradeName("高一", existing))
        // 前后带空格的同一个名字也算撞名（规范化之后相等）
        assertEquals("已经有「高一」这个年级了", GradeRules.checkGradeName(" 高一 ", existing))
        // 改名时传 self：改成自己（或只改了空格）不算冲突
        assertNull(GradeRules.checkGradeName("高二", existing, self = "高二"))
        assertNull(GradeRules.checkGradeName(" 高二 ", existing, self = "高二"))
    }

    // ---------------------------------------------------------------- 年级删除规则（1.22.0 独立成只判顺序）

    @Test
    fun `删除年级只判顺序_最后一个能删_前面的要说明原因`() {
        val defs = listOf("高一", "高二", "高三")
        // 不在清单里
        assertTrue(GradeRules.gradeRemovalError("高四", defs)!!.contains("没有「高四」"))
        // 不是最后一个：删中间或前面的会让后面年级序号错位
        assertTrue(GradeRules.gradeRemovalError("高一", defs)!!.contains("最后一个年级"))
        assertTrue(GradeRules.gradeRemovalError("高二", defs)!!.contains("最后一个年级"))
        // 最后一个 → 能删（里面有没有班是数据层负责搬去「未分组」的，这里不拦）
        assertNull(GradeRules.gradeRemovalError("高三", defs))
        assertEquals(null, GradeRules.gradeRemovalError("高二", listOf("高一", "高二")))
    }

    @Test
    fun `至少要留一个年级_最后一个年级不能删`() {
        val defs = listOf("高一")
        assertTrue(GradeRules.gradeRemovalError("高一", defs)!!.contains("至少要留一个年级"))
        assertTrue(GradeRules.gradeRemovalError("高三", emptyList())!!.contains("没有「高三」"))
    }

    private fun label(code: String, day: LocalDate): String =
        GradeRules.gradeLabelOf(code, null, day, senior)
}
