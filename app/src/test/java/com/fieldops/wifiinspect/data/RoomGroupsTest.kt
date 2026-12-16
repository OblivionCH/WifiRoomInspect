package com.fieldops.wifiinspect.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** 楼层 / 路线分组：清洗、自然排序、分节（1.15.0）。 */
class RoomGroupsTest {

    private val rooms = listOf(
        RoomInfo("高一", "2601", "G1-01"),
        RoomInfo("高一", "2602", "G1-02"),
        RoomInfo("高二", "2501", "G2-01"),
        RoomInfo("高二", "2502", "G2-02"),
        RoomInfo("高三", "2401", "G3-01")
    )

    @Test
    fun `清洗_空串当没有分组`() {
        assertEquals("3F", RoomGroups.normalize("  3F "))
        assertNull(RoomGroups.normalize("   "))
        assertNull(RoomGroups.normalize(null))
    }

    @Test
    fun `分组名太长或不带控制字符校验`() {
        assertNull(RoomGroups.validate(""))
        assertNull(RoomGroups.validate("东楼三层"))
        assertNotNull(RoomGroups.validate("一".repeat(RoomGroups.MAX_LENGTH + 1)))
        assertNotNull(RoomGroups.validate("3F\u0001"))
    }

    @Test
    fun `分节按名字里的数字自然排_未分组永远最后`() {
        val groups = mapOf(
            "G1-01" to "10楼",
            "G1-02" to "2楼",
            "G2-01" to "1楼",
            // 2502 没设分组，2401 的分组只有空白
            "G3-01" to "  "
        )
        val sections = RoomGroups.sections(rooms) { groups[it.id] }
        assertEquals(listOf("1楼", "2楼", "10楼", "未分组"), sections.map { it.name })
        assertEquals(listOf("G2-01"), sections[0].rooms.map { it.id })
        assertEquals(listOf("G2-02", "G3-01"), sections.last().rooms.map { it.id })
    }

    @Test
    fun `同组的班保持传入顺序`() {
        val groups = mapOf("G2-01" to "3F", "G2-02" to "3F")
        val sections = RoomGroups.sections(rooms) { groups[it.id] }
        assertEquals(listOf("3F", "未分组"), sections.map { it.name })
        assertEquals(listOf("G2-01", "G2-02"), sections[0].rooms.map { it.id })
    }

    @Test
    fun `没设任何分组时只有未分组一节`() {
        val sections = RoomGroups.sections(rooms) { null }
        assertEquals(1, sections.size)
        assertEquals(RoomGroups.UNGROUPED, sections[0].name)
        assertEquals(rooms, sections[0].rooms)
    }

    @Test
    fun `names只要已设的分组_按显示顺序`() {
        val groups = mapOf("G1-01" to "10楼", "G1-02" to "2楼", "G2-01" to "2楼")
        assertEquals(listOf("2楼", "10楼"), RoomGroups.names(rooms) { groups[it.id] })
        assertEquals(emptyList<String>(), RoomGroups.names(rooms) { null })
    }

    // ---------------------------------------------------------------- 预设值（1.21.0）

    @Test
    fun `预设楼栋按有没有楼层子项展开成分组值`() {
        val presets = SchoolPresets(
            buildings = listOf("1号楼", "2号楼", "东楼梯"),
            floorsByBuilding = mapOf(
                "1号楼" to listOf("101", "201"),
                "2号楼" to listOf("301")
            )
        )
        assertEquals(
            listOf("1号楼 101", "1号楼 201", "2号楼 301", "东楼梯"),
            RoomGroups.presetNames(presets)
        )
        // 空白 / 重复的预设值规整掉
        assertEquals(
            listOf("3楼"),
            RoomGroups.presetNames(SchoolPresets(buildings = listOf(" 3楼 ", "3楼", " ")))
        )
        assertEquals(emptyList<String>(), RoomGroups.presetNames(SchoolPresets()))
    }

    @Test
    fun `分组视图用上预设值_还没班的预设也成节`() {
        val presets = SchoolPresets(
            buildings = listOf("1号楼", "2号楼", "东楼梯"),
            floorsByBuilding = mapOf("1号楼" to listOf("101", "201"))
        )
        val groups = mapOf("G1-01" to "1号楼 101", "G3-01" to "手写路线")
        val sections = RoomGroups.sections(rooms, presets) { groups[it.id] }
        assertEquals(
            listOf("1号楼 101", "1号楼 201", "2号楼", "东楼梯", "手写路线", "未分组"),
            sections.map { it.name }
        )
        assertEquals(listOf("G1-01"), sections.first().rooms.map { it.id })
        assertEquals(emptyList<String>(), sections.first { it.name == "1号楼 201" }.rooms)
        assertEquals(listOf("G3-01"), sections.first { it.name == "手写路线" }.rooms.map { it.id })
    }

    @Test
    fun `设分组时列出的可选分组包含预设值`() {
        val presets = SchoolPresets(
            buildings = listOf("1号楼", "东楼梯"),
            floorsByBuilding = mapOf("1号楼" to listOf("101"))
        )
        val groups = mapOf("G1-01" to "10楼")
        assertEquals(
            listOf("1号楼 101", "10楼", "东楼梯"),
            RoomGroups.names(rooms, presets) { groups[it.id] }
        )
    }

    @Test
    fun `没数字的分组名排在数字分组之后`() {
        val groups = mapOf("G1-01" to "东楼", "G1-02" to "3楼", "G2-01" to "2楼")
        val sections = RoomGroups.sections(rooms) { groups[it.id] }
        assertEquals(listOf("2楼", "3楼", "东楼", "未分组"), sections.map { it.name })
    }
}
