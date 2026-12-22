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
    fun `批量填入候选_属于这栋楼的班都显示_含已设楼层的`() {
        val presets = SchoolPresets(
            buildings = listOf("1号楼", "2号楼"),
            floorsByBuilding = mapOf("1号楼" to listOf("3楼", "4楼"))
        )
        val classes = listOf(
            RoomInfo("高一", "2601", "A"),   // 没设置任何分组 → 一直显示
            RoomInfo("高一", "2602", "B"),   // 只设了 1号楼（没楼层）→ 选 1号楼时显示
            RoomInfo("高二", "2501", "C"),   // 已设「1号楼 3楼」→ 也属于 1号楼，1.33.0 起显示（批量改楼层）
            RoomInfo("高二", "2502", "D"),   // 设的是 2号楼 → 选 1号楼时不显示
            RoomInfo("高三", "2401", "E")    // 手写路线，拆不出楼栋 → 不显示
        )
        val groupMap = mapOf(
            "B" to "1号楼",
            "C" to "1号楼 3楼",
            "D" to "2号楼",
            "E" to "东楼梯"
        )
        // 还没选楼栋：只列没设置的班
        assertEquals(listOf("A"), RoomGroups.batchCandidates(classes, groupMap, null, presets).map { it.id })
        // 选了 1号楼：没设置的 + 属于 1号楼的（含已设楼层的 C）
        assertEquals(listOf("A", "B", "C"), RoomGroups.batchCandidates(classes, groupMap, "1号楼", presets).map { it.id })
        // 选了 2号楼：没设置的 + 属于 2号楼的（B / C 属于 1号楼，不出现）
        assertEquals(listOf("A", "D"), RoomGroups.batchCandidates(classes, groupMap, "2号楼", presets).map { it.id })
    }

    @Test
    fun `批量填入候选_显示全部班开关列出所有班`() {
        val presets = SchoolPresets(
            buildings = listOf("1号楼", "2号楼"),
            floorsByBuilding = mapOf("1号楼" to listOf("3楼"))
        )
        val classes = listOf(
            RoomInfo("高一", "2601", "A"),
            RoomInfo("高一", "2602", "B"),
            RoomInfo("高二", "2501", "C"),
            RoomInfo("高三", "2401", "E"),
            RoomInfo("高三", "2401", "E")    // 重复 id 只留一个
        )
        val groupMap = mapOf("B" to "1号楼", "C" to "1号楼 3楼", "E" to "东楼梯")
        // showAll：全部班都显示（含 2号楼没设的、手写路线的），重复 id 去重
        assertEquals(
            listOf("A", "B", "C", "E"),
            RoomGroups.batchCandidates(classes, groupMap, null, presets, showAll = true).map { it.id }
        )
        // 关掉开关回到默认口径：没选楼栋只列没设置的
        assertEquals(listOf("A"), RoomGroups.batchCandidates(classes, groupMap, null, presets).map { it.id })
    }

    @Test
    fun `批量填入候选_重复id只留一个`() {
        val presets = SchoolPresets(buildings = listOf("1号楼"))
        val classes = listOf(RoomInfo("高一", "1班", "X"), RoomInfo("高一", "1班", "X"))
        assertEquals(1, RoomGroups.batchCandidates(classes, emptyMap(), "1号楼", presets).size)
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
        // 1.24.0 起预设楼栋优先：1号楼 101（第 1 栋）→ 东楼梯（第 2 栋）→ 手写的 10楼 排最后
        assertEquals(
            listOf("1号楼 101", "东楼梯", "10楼"),
            RoomGroups.names(rooms, presets) { groups[it.id] }
        )
    }

    // ---------------------------------------------------------------- 预设楼栋顺序（1.24.0）

    @Test
    fun `分组视图先按预设楼栋顺序排_同栋按数字_手写路线排最后`() {
        val presets = SchoolPresets(
            buildings = listOf("2号楼", "1号楼", "东楼梯"),
            floorsByBuilding = mapOf(
                "1号楼" to listOf("201", "101"),
                "2号楼" to listOf("301")
            )
        )
        val groups = mapOf(
            "G1-01" to "10楼",
            "G1-02" to "1号楼 201",
            "G2-01" to "2号楼 301",
            "G2-02" to "东楼梯"
        )
        val sections = RoomGroups.sections(rooms, presets) { groups[it.id] }
        // 2号楼排第 1 → 1号楼（同栋按数字：101 在 201 前）→ 东楼梯 → 手写 10楼 → 未分组
        assertEquals(
            listOf("2号楼 301", "1号楼 101", "1号楼 201", "东楼梯", "10楼", "未分组"),
            sections.map { it.name }
        )
        assertEquals(
            listOf("2号楼 301", "1号楼 101", "1号楼 201", "东楼梯", "10楼"),
            RoomGroups.names(rooms, presets) { groups[it.id] }
        )
    }

    @Test
    fun `调整预设楼栋顺序后分组视图跟着同步`() {
        val before = SchoolPresets(
            buildings = listOf("2号楼", "1号楼"),
            floorsByBuilding = mapOf(
                "1号楼" to listOf("101"),
                "2号楼" to listOf("301")
            )
        )
        val groups = mapOf("G1-01" to "1号楼 101", "G2-01" to "2号楼 301")
        assertEquals(
            listOf("2号楼 301", "1号楼 101", "未分组"),
            RoomGroups.sections(rooms, before) { groups[it.id] }.map { it.name }
        )
        // 「批量填入分组」里把 1号楼 拖到 2号楼 前面 → 落盘的 presets 顺序变了 → 分组视图同步
        val after = SchoolPresetRules.reorderBuildings(before, listOf("1号楼", "2号楼"))
        assertEquals(
            listOf("1号楼 101", "2号楼 301", "未分组"),
            RoomGroups.sections(rooms, after) { groups[it.id] }.map { it.name }
        )
    }

    @Test
    fun `手写的楼栋内分组也按所属预设楼栋排`() {
        val presets = SchoolPresets(
            buildings = listOf("2号楼", "1号楼"),
            floorsByBuilding = mapOf(
                "1号楼" to listOf("101"),
                "2号楼" to listOf("301")
            )
        )
        // 「1号楼 999」不在预设楼层里，但楼栋认得出是 1号楼 → 跟 1号楼 一起排
        val groups = mapOf("G1-01" to "1号楼 999", "G2-01" to "2号楼 301")
        assertEquals(
            listOf("2号楼 301", "1号楼 101", "1号楼 999", "未分组"),
            RoomGroups.sections(rooms, presets) { groups[it.id] }.map { it.name }
        )
    }

    @Test
    fun `没数字的分组名排在数字分组之后`() {
        val groups = mapOf("G1-01" to "东楼", "G1-02" to "3楼", "G2-01" to "2楼")
        val sections = RoomGroups.sections(rooms) { groups[it.id] }
        assertEquals(listOf("2楼", "3楼", "东楼", "未分组"), sections.map { it.name })
    }
}
