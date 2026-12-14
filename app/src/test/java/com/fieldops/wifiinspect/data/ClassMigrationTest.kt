package com.fieldops.wifiinspect.data

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 老班号 → 班号编码的转换方案。
 *
 * 这一步是**不可撤销的批量操作**：一次改 48 个班的显示名。改错了用户得逐个核，
 * 所以规则里"转不了就别猜"比"尽量多转"重要得多。
 */
class ClassMigrationTest {

    private val senior = listOf("高一", "高二", "高三")

    /** 2026 年 12 月：高一是 26 级、高二是 25 级、高三是 24 级。 */
    private val today = LocalDate.of(2026, 12, 14)

    @Test
    fun `三个年级各自推到自己那一年的入学年`() {
        val plan = ClassMigration.plan(
            listOf(
                room("高一", "1班", "G1-01"),
                room("高二", "1班", "G2-01"),
                room("高三", "16班", "G3-16")
            ),
            today,
            senior
        )
        assertEquals(mapOf("G1-01" to "2601", "G2-01" to "2501", "G3-16" to "2416"), plan.changes)
        assertEquals(3, plan.convertible)
        assertEquals(0, plan.kept)
    }

    @Test
    fun `同一批班号在九月之后整体上移一级`() {
        // 同一个清单，明年 9 月再转一次，结果不同 —— 这正是"年级不该存"的理由
        val rooms = listOf(room("高一", "1班", "G1-01"))
        val thisYear = ClassMigration.plan(rooms, LocalDate.of(2026, 12, 14), senior)
        val nextYear = ClassMigration.plan(rooms, LocalDate.of(2027, 9, 1), senior)
        assertEquals("2601", thisYear.changes["G1-01"])
        assertEquals("2701", nextYear.changes["G1-01"])
    }

    @Test
    fun `已经是班号的不用再转`() {
        val plan = ClassMigration.plan(listOf(room("高二", "2501", "G2-01")), today, senior)
        assertFalse(plan.hasWork)
        assertNull(plan.rows.single().to)
        assertEquals("已经是班号", plan.rows.single().note)
    }

    @Test
    fun `不是数字的班号原样保留`() {
        val plan = ClassMigration.plan(
            listOf(room("高一", "实验班", "G1-17"), room("高一", "1班", "G1-01")),
            today,
            senior
        )
        assertEquals(1, plan.convertible)
        val kept = plan.rows.first { it.id == "G1-17" }
        assertNull(kept.to)
        assertEquals("班号不是数字", kept.note)
    }

    @Test
    fun `年级不在学制内就不猜`() {
        // 已毕业分组、或者手改清单改出来的怪年级
        val plan = ClassMigration.plan(
            listOf(room(GradeRules.GRADUATED_LABEL, "1班", "G0-01")),
            today,
            senior
        )
        assertFalse(plan.hasWork)
        assertEquals("年级不在学制内", plan.rows.single().note)
    }

    @Test
    fun `同一年级里算成同一个班号时只转第一个`() {
        // 「1班」和「01班」都会算成 2601，第二个必须留着让人自己处理
        val plan = ClassMigration.plan(
            listOf(room("高一", "1班", "G1-01"), room("高一", "01班", "G1-02")),
            today,
            senior
        )
        assertEquals(mapOf("G1-01" to "2601"), plan.changes)
        val second = plan.rows.first { it.id == "G1-02" }
        assertNull(second.to)
        assertTrue(second.note!!.startsWith("与「1班」重复"))
    }

    @Test
    fun `不同年级算成同一个班号不算冲突`() {
        // 高一 2601 和高二 2501 是不同年份，撞不上；这条盯的是"按年级分组才不误判"
        val plan = ClassMigration.plan(
            listOf(room("高一", "1班", "G1-01"), room("高二", "1班", "G2-01")),
            today,
            senior
        )
        assertEquals(2, plan.convertible)
    }

    @Test
    fun `改动要把全角空格和多余空白也算进去`() {
        // 班号前面带空格的老数据（手工改过清单）也得能转
        val plan = ClassMigration.plan(listOf(room("高一", " 1班 ", "G1-01")), today, senior)
        assertEquals("2601", plan.changes["G1-01"])
    }

    @Test
    fun `小学的年级顺序也按学制算`() {
        val primary = listOf("一年级", "二年级", "三年级", "四年级", "五年级", "六年级")
        val plan = ClassMigration.plan(
            listOf(room("一年级", "1班", "P1-01"), room("六年级", "3班", "P6-03")),
            today,
            primary
        )
        // 一年级是 2026 级，六年级往前倒五年 = 2021 级
        assertEquals(mapOf("P1-01" to "2601", "P6-03" to "2103"), plan.changes)
    }

    private fun room(grade: String, label: String, id: String) = RoomInfo(grade, label, id)
}
