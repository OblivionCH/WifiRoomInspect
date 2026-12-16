package com.fieldops.wifiinspect.data

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 已存 WiFi 对应值的导出备份（1.21.0）：导出后从「从文件导入」选回来能还原。 */
class SsidBackupTest {

    private val classes = listOf(
        RoomInfo("高一", "2601", "G1-01"),
        RoomInfo("高一", "2602", "G1-02"),
        RoomInfo("高二", "2501", "G2-01"),
        RoomInfo("高二", "1班", "G2-02")
    )
    private val today = LocalDate.of(2026, 12, 16)

    @Test
    fun `只导出存过 SSID 的班_分组随行导出并带说明头`() {
        val csv = SsidBackup.toCsv(
            classes,
            ssidMap = mapOf("G1-01" to "HYZ-01", "G2-01" to "HYZ-03", "G1-02" to "   "),
            groupMap = mapOf("G1-01" to "3楼", "G2-01" to "1号楼 301"),
            today = today
        )
        val lines = csv.trimEnd('\n').lines()
        assertEquals("# 班级巡检 WiFi 对应表备份（2026-12-16）", lines[0])
        assertTrue(lines[1].startsWith("# 共 2 个班"))
        assertTrue(lines[2].startsWith("#"))
        assertEquals(listOf("高一2601,HYZ-01,3楼", "高二2501,HYZ-03,1号楼 301"), lines.drop(3))
        assertFalse(csv.contains("2602"))
        assertFalse(csv.contains("G2-02"))
    }

    @Test
    fun `含逗号和引号的 SSID 按 CSV 转义且能还原`() {
        val csv = SsidBackup.toCsv(
            classes.take(1),
            ssidMap = mapOf("G1-01" to "HYZ,1\"x"),
            groupMap = mapOf("G1-01" to "1号楼 301"),
            today = today
        )
        assertEquals("高一2601,\"HYZ,1\"\"x\",1号楼 301", csv.trimEnd('\n').lines().last())
        // 经过文件导入（按引号切开再拼回 Tab 列）能原样还原，分组里的空格也不丢
        val imported = SsidImport.parseDelimited(csv)
        val plan = SsidTable.plan(imported, classes)
        assertEquals(1, plan.entries.size)
        assertEquals("HYZ,1\"x", plan.entries.single().ssid)
        assertEquals("1号楼 301", plan.entries.single().group)
    }

    @Test
    fun `导出再导入能一对一还原 SSID 和分组`() {
        val ssidMap = mapOf("G1-01" to "HYZ-01", "G1-02" to "HYZ-02", "G2-01" to "HYZ-03")
        val groupMap = mapOf("G1-01" to "3楼", "G1-02" to "3楼", "G2-01" to "1号楼 301")
        val csv = SsidBackup.toCsv(classes, ssidMap, groupMap, today)
        val text = SsidImport.parseDelimited(csv)
        val plan = SsidTable.plan(text, classes)
        assertTrue(plan.unmatched.isEmpty())
        assertTrue(plan.invalid.isEmpty())
        assertEquals(3, plan.entries.size)
        val byId = plan.entries.associateBy { it.room.id }
        assertEquals("HYZ-01", byId.getValue("G1-01").ssid)
        assertEquals("3楼", byId.getValue("G1-01").group)
        assertEquals("HYZ-02", byId.getValue("G1-02").ssid)
        assertEquals("HYZ-03", byId.getValue("G2-01").ssid)
        assertEquals("1号楼 301", byId.getValue("G2-01").group)
    }

    @Test
    fun `toBytes 带 utf8 bom`() {
        val bytes = SsidBackup.toBytes(classes.take(1), mapOf("G1-01" to "HYZ-01"), emptyMap(), today)
        assertEquals(0xEF.toByte(), bytes[0])
        assertEquals(0xBB.toByte(), bytes[1])
        assertEquals(0xBF.toByte(), bytes[2])
        val decoded = SsidImport.decodeText(bytes)
        assertTrue(decoded.startsWith("# 班级巡检 WiFi 对应表备份"))
    }

    @Test
    fun `suggestedFileName 去掉文件名里不能用的字符`() {
        assertEquals("WiFi对应表备份-弘益高中-20261216.csv", SsidBackup.suggestedFileName(" 弘益高中 ", today))
        assertEquals("WiFi对应表备份-实验_1_学校-20261216.csv", SsidBackup.suggestedFileName("实验/1:学校", today))
        assertTrue(SsidBackup.suggestedFileName("   ", today).startsWith("WiFi对应表备份-学校-"))
        // 超长校名截断到 24 字
        assertTrue(SsidBackup.suggestedFileName("一".repeat(40), today).contains("-" + "一".repeat(24) + "-"))
    }
}
