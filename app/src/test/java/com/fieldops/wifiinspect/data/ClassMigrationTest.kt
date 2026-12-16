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

    // ---------------------------------------------------------------- 1.20.0 互转 / 移入年级

    @Test
    fun `编码转回手写班名_年级钉在当前推出来的那个年级`() {
        val plan = ClassMigration.planBack(
            listOf(
                room("高一", "2601", "G1-01"),
                room("高二", "2502", "G2-02"),
                room("高三", "2416", "G3-16"),
                room("高一", "实验班", "G1-17")
            ),
            today,
            senior
        )
        assertEquals(ClassMigration.Direction.TO_LABEL, plan.direction)
        assertEquals(mapOf("G1-01" to "1班", "G2-02" to "2班", "G3-16" to "16班"), plan.changes)
        assertEquals("高一", plan.grades["G1-01"])
        assertEquals("高二", plan.grades["G2-02"])
        assertEquals("高三", plan.grades["G3-16"])
        assertEquals(3, plan.convertible)
        assertEquals(1, plan.kept)
        val handwritten = plan.rows.first { it.id == "G1-17" }
        assertNull(handwritten.to)
        assertEquals("已经是手写班名", handwritten.note)
    }

    @Test
    fun `转回手写时同年级已有同一班号就跳过`() {
        // 高一已经有「1班」，2601 转回来也叫「1班」——不能悄悄造出两个 1 班
        val plan = ClassMigration.planBack(
            listOf(room("高一", "1班", "G1-01"), room("高一", "2601", "G1-02")),
            today,
            senior
        )
        assertFalse(plan.hasWork)
        val kept = plan.rows.first { it.id == "G1-02" }
        assertNull(kept.to)
        assertEquals("与「1班」重复", kept.note)
    }

    @Test
    fun `已毕业或未入学的编码班没有可挂年级_不转回手写`() {
        val plan = ClassMigration.planBack(
            listOf(
                room(GradeRules.GRADUATED_LABEL, "2101", "G0-01"),
                room(GradeRules.NOT_STARTED_LABEL, "2801", "G9-01")
            ),
            today,
            senior
        )
        assertFalse(plan.hasWork)
        plan.rows.forEach { row ->
            assertNull(row.to)
            assertEquals("这个班现在没有可挂的年级", row.note)
        }
    }

    @Test
    fun `批量移入年级_编码班按目标年级重算编码`() {
        val all = listOf(
            room("高一", "2601", "G1-01"),
            room("高一", "2602", "G1-02"),
            room("高二", "2501", "G2-01")
        )
        val plan = ClassMigration.planMoveToGrade(all, setOf("G1-02"), "高二", today, senior)
        assertEquals(ClassMigration.Direction.MOVE_GRADE, plan.direction)
        assertEquals(mapOf("G1-02" to "2502"), plan.changes)
        assertTrue(plan.grades.containsKey("G1-02"))
        assertNull(plan.grades["G1-02"])
        assertEquals(1, plan.convertible)
    }

    @Test
    fun `批量移入年级_编码冲突要标出来不转`() {
        // 高二已有 2501：高一的 2602 移进去变 2502 可以；2601 会撞 2501 不能转
        val all = listOf(
            room("高一", "2601", "G1-01"),
            room("高一", "2602", "G1-02"),
            room("高二", "2501", "G2-01")
        )
        val plan = ClassMigration.planMoveToGrade(all, setOf("G1-01", "G1-02"), "高二", today, senior)
        assertEquals(mapOf("G1-02" to "2502"), plan.changes)
        val blocked = plan.rows.first { it.id == "G1-01" }
        assertNull(blocked.to)
        assertEquals("与「2501」重复", blocked.note)
    }

    @Test
    fun `批量移入年级_手写班名只改人工年级`() {
        val all = listOf(
            room("高一", "2班", "G1-02"),
            room("高二", "2501", "G2-01")
        )
        val plan = ClassMigration.planMoveToGrade(all, setOf("G1-02"), "高二", today, senior)
        assertEquals(mapOf("G1-02" to "2班"), plan.changes)
        assertEquals("高二", plan.grades["G1-02"])
        assertEquals("2班", plan.rows.single().to)
    }

    @Test
    fun `批量移入年级_手写班名和编码班号在同一级算同一个班号`() {
        // 高二已有手写的「2班」，把高一的编码 2602 移进高二也叫 2 班 —— 冲突
        val all = listOf(
            room("高一", "2602", "G1-02"),
            room("高二", "2班", "G2-02")
        )
        val plan = ClassMigration.planMoveToGrade(all, setOf("G1-02"), "高二", today, senior)
        assertFalse(plan.hasWork)
        assertEquals("与「2班」重复", plan.rows.single().note)
    }

    @Test
    fun `批量移入年级_已经在目标年级的跳过`() {
        val all = listOf(room("高二", "2501", "G2-01"))
        val plan = ClassMigration.planMoveToGrade(all, setOf("G2-01"), "高二", today, senior)
        assertFalse(plan.hasWork)
        assertEquals("已经在这个年级", plan.rows.single().note)
    }

    // ---------------------------------------------------------------- 1.21.0 混合写法 / 坏年级

    @Test
    fun `同一年级已有编码班时手写1班不再转成撞车的编码`() {
        // 混合清单：2601 已经在高一，另一个手写「1班」不能再转成 2601
        val plan = ClassMigration.plan(
            listOf(room("高一", "2601", "C-01"), room("高一", "1班", "G1-01")),
            today,
            senior
        )
        assertEquals("已经是班号", plan.rows.first { it.id == "C-01" }.note)
        assertNull(plan.changes["G1-01"])
        assertTrue(plan.rows.first { it.id == "G1-01" }.note!!.contains("与「2601」重复"))
    }

    @Test
    fun `同一年级里编码班先占位_与清单顺序无关`() {
        // 手写班排在编码班前面：编码班照样先占住 2601
        val plan = ClassMigration.plan(
            listOf(room("高一", "1班", "G1-01"), room("高一", "2601", "C-01")),
            today,
            senior
        )
        assertNull(plan.changes["G1-01"])
        assertEquals("已经是班号", plan.rows.first { it.id == "C-01" }.note)
    }

    @Test
    fun `坏数据年级是字符串 null 的班不参与转回手写`() {
        // 1.20.x 在 Android 上把 JSON null 读成「null」时存回的脏年级：
        // 不能把「null」当成真年级钉下去
        val plan = ClassMigration.planBack(
            listOf(room("null", "2601", "C-01"), room("null", "1班", "G1-01")),
            today,
            senior
        )
        val coded = plan.rows.first { it.id == "C-01" }
        assertNull(coded.to)
        assertEquals("这个班现在没有可挂的年级", coded.note)
        assertFalse(plan.hasWork)
    }

    private fun room(grade: String, label: String, id: String) = RoomInfo(grade, label, id)
}
