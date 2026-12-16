package com.fieldops.wifiinspect.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 学校预设的纯规则（1.16.0）：楼栋 / 楼层预设、SSID 前缀预设、以及「点前缀怎么改输入」。
 *
 * 预设只是输入快捷方式，所以这里既钉「脏值 / 重复 / 超限要挡住」，
 * 也钉「非预设前缀不会被限制或剥掉」—— 后者是现场例外网络能用的前提。
 */
class SchoolPresetsTest {

    @Test
    fun `楼栋名清洗_去首尾空白_压中间空白_全角空格当空白`() {
        assertEquals("1 号楼 东", SchoolPresetRules.normalizeBuilding("  1 号楼\u3000东 "))
        assertEquals("1号楼", SchoolPresetRules.normalizeBuilding("\t1号楼\n"))
    }

    @Test
    fun `添加楼栋_清洗后追加到末尾`() {
        val result = SchoolPresetRules.addBuilding(listOf("1号楼"), "  2 号楼  ")
        assertNull(result.error)
        assertEquals(listOf("1号楼", "2 号楼"), result.items)
    }

    @Test
    fun `楼栋为空_给能看懂的提示且不改原列表`() {
        val before = listOf("1号楼")
        val result = SchoolPresetRules.addBuilding(before, "   ")
        assertEquals("先填楼栋 / 楼层名", result.error)
        assertEquals(before, result.items)
    }

    @Test
    fun `楼栋超16字或带控制字符要挡`() {
        assertEquals(
            "楼栋 / 楼层名最长 16 个字",
            SchoolPresetRules.addBuilding(emptyList(), "一二三四五六七八九十一二三四五六七").error
        )
        assertEquals(
            "楼栋 / 楼层名里不能有控制字符",
            SchoolPresetRules.addBuilding(emptyList(), "1号\n楼").error
        )
    }

    @Test
    fun `楼栋重复忽略大小写和多余空白`() {
        val result = SchoolPresetRules.addBuilding(listOf("A 楼"), " a  楼 ")
        assertEquals("已经有「a 楼」了", result.error)
        assertEquals(listOf("A 楼"), result.items)
    }

    @Test
    fun `楼栋最多30个`() {
        val full = (1..SchoolPresetRules.MAX_BUILDINGS).map { "${it}号楼" }
        val result = SchoolPresetRules.addBuilding(full, "31号楼")
        assertEquals("最多设 30 个楼栋 / 楼层预设", result.error)
        assertEquals(SchoolPresetRules.MAX_BUILDINGS, result.items.size)
    }

    @Test
    fun `前缀只去首尾空白_中间空格保留`() {
        assertEquals("HYZ-", SchoolPresetRules.normalizePrefix("  HYZ- "))
        assertEquals("HY Z-", SchoolPresetRules.normalizePrefix(" HY Z- "))
    }

    @Test
    fun `添加前缀_首尾空白去掉`() {
        val result = SchoolPresetRules.addPrefix(listOf("HYZ-"), " HY- ")
        assertNull(result.error)
        assertEquals(listOf("HYZ-", "HY-"), result.items)
    }

    @Test
    fun `前缀为空或带控制字符或超32字节要挡`() {
        assertEquals("先填 SSID 前缀", SchoolPresetRules.addPrefix(emptyList(), "  ").error)
        assertEquals("前缀里不能有控制字符", SchoolPresetRules.addPrefix(emptyList(), "HY\nZ").error)
        assertEquals(
            "前缀最长 32 字节（中文一个字算 3 字节），现在是 33 字节",
            SchoolPresetRules.addPrefix(emptyList(), "教室网络测试信号覆盖良").error
        )
    }

    @Test
    fun `前缀重复忽略大小写`() {
        val result = SchoolPresetRules.addPrefix(listOf("HYZ-"), "hyz-")
        assertEquals("已经有「hyz-」这个前缀了", result.error)
        assertEquals(listOf("HYZ-"), result.items)
    }

    @Test
    fun `前缀最多12个`() {
        val full = (1..SchoolPresetRules.MAX_PREFIXES).map { "P$it-" }
        val result = SchoolPresetRules.addPrefix(full, "P99-")
        assertEquals("最多设 12 个前缀预设", result.error)
        assertEquals(SchoolPresetRules.MAX_PREFIXES, result.items.size)
    }

    @Test
    fun `clean_丢空项_去重保序`() {
        val cleaned = SchoolPresetRules.clean(
            SchoolPresets(
                buildings = listOf(" 1号楼 ", "", "1号楼", "2号楼", "  "),
                ssidPrefixes = listOf("HYZ-", "HYZ-", " ", "hyz-", "HY-")
            )
        )
        assertEquals(listOf("1号楼", "2号楼"), cleaned.buildings)
        assertEquals(listOf("HYZ-", "HY-"), cleaned.ssidPrefixes)
    }

    @Test
    fun `validate_逐项合法并拦重复_通过时返回null`() {
        assertNull(SchoolPresetRules.validate(SchoolPresets(listOf("1号楼"), listOf("HYZ-"))))
        assertEquals(
            "楼栋 / 楼层预设里有重复的「1号楼」",
            SchoolPresetRules.validate(SchoolPresets(buildings = listOf("1号楼", " 1号楼 ")))
        )
        assertEquals(
            "SSID 前缀预设里有重复的「hyz-」",
            SchoolPresetRules.validate(SchoolPresets(ssidPrefixes = listOf("HYZ-", "hyz-")))
        )
    }

    @Test
    fun `applyPrefix_空输入就是前缀本身`() {
        assertEquals("HYZ-", SchoolPresetRules.applyPrefix("", "HYZ-", listOf("HYZ-")))
        assertEquals("HYZ-", SchoolPresetRules.applyPrefix("   ", " HYZ- ", listOf("HYZ-")))
    }

    @Test
    fun `applyPrefix_手打裸班号前面补前缀`() {
        assertEquals("HYZ-2501", SchoolPresetRules.applyPrefix("2501", "HYZ-", listOf("HYZ-")))
    }

    @Test
    fun `applyPrefix_已有预设前缀换成新前缀_后面保留`() {
        val known = listOf("HYZ-", "HYX-")
        assertEquals("HYX-2501", SchoolPresetRules.applyPrefix("HYZ-2501", "HYX-", known))
        assertEquals("HYX-{floor}-{no}", SchoolPresetRules.applyPrefix("HYZ-{floor}-{no}", "HYX-", known))
    }

    @Test
    fun `applyPrefix_再点同一前缀不叠加_大小写归一`() {
        assertEquals("HYZ-2501", SchoolPresetRules.applyPrefix("hyz-2501", "HYZ-", listOf("HYZ-")))
        assertEquals("HYZ-", SchoolPresetRules.applyPrefix("HYZ-", "HYZ-", listOf("HYZ-")))
    }

    @Test
    fun `applyPrefix_非预设前缀不当已知前缀剥掉`() {
        assertEquals(
            "HYZ-CUSTOM-2501",
            SchoolPresetRules.applyPrefix("CUSTOM-2501", "HYZ-", listOf("HYZ-"))
        )
    }

    @Test
    fun `applyPrefix_模板以占位符开头也直接加前缀`() {
        assertEquals(
            "HYZ-{floor}-{no}",
            SchoolPresetRules.applyPrefix("{floor}-{no}", "HYZ-", listOf("HYZ-"))
        )
    }

    @Test
    fun `activePrefix_命中多个取最长_没有命中返回null`() {
        assertEquals("HYZ-1-", SchoolPresetRules.activePrefix("HYZ-1-01", listOf("HYZ-", "HYZ-1-")))
        assertEquals("HYZ-", SchoolPresetRules.activePrefix("hyz-2501", listOf("HYZ-")))
        assertNull(SchoolPresetRules.activePrefix("", listOf("HYZ-")))
        assertNull(SchoolPresetRules.activePrefix("ABC-01", listOf("HYZ-")))
        assertTrue(SchoolPresetRules.activePrefix("HYZ-", emptyList()) == null)
    }

    // ---------------------------------------------------------------- 1.20.0 楼层 / 房间号

    @Test
    fun `给楼栋加楼层房间号_挂在对应楼栋下`() {
        val base = SchoolPresets(buildings = listOf("1号楼", "2号楼"))
        val added = SchoolPresetRules.addFloor(base, "1号楼", "  3楼 ")
        assertNull(added.error)
        assertEquals(listOf("3楼"), added.presets.floorsOf("1号楼"))
        assertEquals(emptyList<String>(), added.presets.floorsOf("2号楼"))
        val again = SchoolPresetRules.addFloor(added.presets, "1号楼", "301")
        assertEquals(listOf("3楼", "301"), again.presets.floorsOf("1号楼"))
    }

    @Test
    fun `楼层房间号校验_空_超长_控制字符_重复_不存在楼栋`() {
        val base = SchoolPresets(buildings = listOf("1号楼"))
        assertEquals("先填楼层 / 房间号", SchoolPresetRules.addFloor(base, "1号楼", "  ").error)
        assertEquals(
            "楼层 / 房间号最长 16 个字",
            SchoolPresetRules.addFloor(base, "1号楼", "一二三四五六七八九十一二三四五六七").error
        )
        assertEquals(
            "楼层 / 房间号里不能有控制字符",
            SchoolPresetRules.addFloor(base, "1号楼", "3\n楼").error
        )
        val once = SchoolPresetRules.addFloor(base, "1号楼", "3楼").presets
        assertEquals(
            "「1号楼」里已经有「3楼」了",
            SchoolPresetRules.addFloor(once, "1号楼", " 3楼 ").error
        )
        assertEquals("清单里没有「9号楼」这个楼栋", SchoolPresetRules.addFloor(base, "9号楼", "3楼").error)
    }

    @Test
    fun `删除楼层和删除楼栋会清掉挂靠配置`() {
        val base = SchoolPresets(buildings = listOf("1号楼", "2号楼"), ssidPrefixes = listOf("HYZ-"))
        val withFloor = SchoolPresetRules.addFloor(base, "1号楼", "3楼").presets
        val bound = SchoolPresetRules.togglePrefixBinding(withFloor, "1号楼", "HYZ-")
        assertEquals("HYZ-", bound.prefixOf("1号楼"))
        val floorGone = SchoolPresetRules.removeFloor(bound, "1号楼", "3楼")
        assertTrue(floorGone.floorsByBuilding.isEmpty())
        // 删楼层不动楼栋与前缀绑定
        assertEquals("HYZ-", floorGone.prefixOf("1号楼"))
        val removed = SchoolPresetRules.removeBuilding(bound, "1号楼")
        assertEquals(listOf("2号楼"), removed.buildings)
        assertNull(removed.prefixOf("1号楼"))
        assertTrue(removed.prefixByBuilding.isEmpty())
    }

    @Test
    fun `绑定前缀_再点一次解绑_点别的前缀换绑`() {
        val base = SchoolPresets(
            buildings = listOf("1号楼"),
            ssidPrefixes = listOf("HYZ-", "HYX-")
        )
        val one = SchoolPresetRules.togglePrefixBinding(base, "1号楼", "HYZ-")
        assertEquals("HYZ-", one.prefixOf("1号楼"))
        val swapped = SchoolPresetRules.togglePrefixBinding(one, "1号楼", "HYX-")
        assertEquals("HYX-", swapped.prefixOf("1号楼"))
        val off = SchoolPresetRules.togglePrefixBinding(swapped, "1号楼", "HYX-")
        assertNull(off.prefixOf("1号楼"))
        // 不存在的楼栋 / 前缀不生效
        assertEquals(base, SchoolPresetRules.togglePrefixBinding(base, "2号楼", "HYZ-"))
        assertEquals(base, SchoolPresetRules.togglePrefixBinding(base, "1号楼", "ZZ-"))
    }

    @Test
    fun `删除前缀会把指向它的绑定一起清掉`() {
        val base = SchoolPresets(
            buildings = listOf("1号楼"),
            ssidPrefixes = listOf("HYZ-", "HYX-")
        )
        val bound = SchoolPresetRules.togglePrefixBinding(base, "1号楼", "HYZ-")
        val removed = SchoolPresetRules.removePrefix(bound, "HYZ-")
        assertEquals(listOf("HYX-"), removed.ssidPrefixes)
        assertTrue(removed.prefixByBuilding.isEmpty())
    }

    @Test
    fun `clean_楼层和绑定对齐到规范楼栋名_丢弃孤儿配置`() {
        val cleaned = SchoolPresetRules.clean(
            SchoolPresets(
                buildings = listOf(" 1号楼 ", "2号楼"),
                ssidPrefixes = listOf(" HYZ- "),
                floorsByBuilding = mapOf("1号楼" to listOf(" 3楼 ", "3楼", "301"), "9号楼" to listOf("1楼")),
                prefixByBuilding = mapOf("1号楼" to "hyz-", "9号楼" to "HYZ-", "2号楼" to "XX-")
            )
        )
        assertEquals(listOf("1号楼", "2号楼"), cleaned.buildings)
        assertEquals(mapOf("1号楼" to listOf("3楼", "301")), cleaned.floorsByBuilding)
        assertEquals(mapOf("1号楼" to "HYZ-"), cleaned.prefixByBuilding)
    }

    @Test
    fun `validate_楼层和绑定必须挂在已有楼栋与前缀上`() {
        assertEquals(
            "楼层 / 房间号挂在不存在的楼栋「9号楼」上",
            SchoolPresetRules.validate(
                SchoolPresets(
                    buildings = listOf("1号楼"),
                    floorsByBuilding = mapOf("9号楼" to listOf("3楼"))
                )
            )
        )
        assertEquals(
            "「1号楼」的楼层 / 房间号里有重复的「3楼」",
            SchoolPresetRules.validate(
                SchoolPresets(
                    buildings = listOf("1号楼"),
                    floorsByBuilding = mapOf("1号楼" to listOf("3楼", " 3楼 "))
                )
            )
        )
        assertEquals(
            "SSID 前缀绑在不存在的楼栋「9号楼」上",
            SchoolPresetRules.validate(
                SchoolPresets(
                    buildings = listOf("1号楼"),
                    ssidPrefixes = listOf("HYZ-"),
                    prefixByBuilding = mapOf("9号楼" to "HYZ-")
                )
            )
        )
        assertEquals(
            "「1号楼」绑定的前缀「XX-」不在前缀预设里",
            SchoolPresetRules.validate(
                SchoolPresets(
                    buildings = listOf("1号楼"),
                    ssidPrefixes = listOf("HYZ-"),
                    prefixByBuilding = mapOf("1号楼" to "XX-")
                )
            )
        )
        assertNull(
            SchoolPresetRules.validate(
                SchoolPresets(
                    buildings = listOf("1号楼"),
                    ssidPrefixes = listOf("HYZ-"),
                    floorsByBuilding = mapOf("1号楼" to listOf("3楼", "301")),
                    prefixByBuilding = mapOf("1号楼" to "HYZ-")
                )
            )
        )
    }

    // ---------------------------------------------------------------- 1.20.0 FloorPicker

    private val locationPresets = SchoolPresets(
        buildings = listOf("1号楼", "2号楼", "东楼梯"),
        ssidPrefixes = listOf("HYZ-", "HYX-"),
        floorsByBuilding = mapOf("1号楼" to listOf("3楼", "301")),
        prefixByBuilding = mapOf("1号楼" to "HYZ-")
    )

    @Test
    fun `楼层选择_拼出楼栋加楼层_没楼栋就是纯手写名`() {
        assertEquals("1号楼 301", FloorPicker.compose("1号楼", "301"))
        assertEquals("1号楼", FloorPicker.compose("1号楼", null))
        assertEquals("3楼", FloorPicker.compose(null, "3楼"))
        assertNull(FloorPicker.compose("  ", null))
    }

    @Test
    fun `楼层选择_从已保存的分组名拆回楼栋和楼层`() {
        assertEquals(FloorPicker.Selection("1号楼", "301"), FloorPicker.parse("1号楼 301", locationPresets))
        assertEquals(FloorPicker.Selection("1号楼", null), FloorPicker.parse("1号楼", locationPresets))
        // 东楼梯是楼栋预设（无楼层），只拆到楼栋
        assertEquals(FloorPicker.Selection("东楼梯", null), FloorPicker.parse("东楼梯", locationPresets))
        assertEquals(FloorPicker.Selection(null, null), FloorPicker.parse("手写路线A", locationPresets))
        assertEquals(FloorPicker.Selection(null, null), FloorPicker.parse(null, locationPresets))
        assertEquals(listOf("3楼", "301"), FloorPicker.options(locationPresets, "1号楼"))
        assertTrue(FloorPicker.options(locationPresets, "2号楼").isEmpty())
    }

    @Test
    fun `只取楼栋_楼栋加楼层截到楼栋_手写路线和纯楼层原样保留`() {
        assertEquals("1号楼", FloorPicker.buildingOnly("1号楼 301", locationPresets))
        assertEquals("1号楼", FloorPicker.buildingOnly("1号楼", locationPresets))
        assertEquals("东楼梯", FloorPicker.buildingOnly("东楼梯", locationPresets))
        assertEquals("3楼", FloorPicker.buildingOnly("3楼", locationPresets))
        assertEquals("手写路线A", FloorPicker.buildingOnly("手写路线A", locationPresets))
        assertNull(FloorPicker.buildingOnly(null, locationPresets))
        assertNull(FloorPicker.buildingOnly("  ", locationPresets))
    }

    @Test
    fun `楼层绑定的前缀_按分组名也能找到`() {
        assertEquals("HYZ-", FloorPicker.boundPrefix(locationPresets, "1号楼 301"))
        assertEquals("HYZ-", FloorPicker.boundPrefix(locationPresets, "1号楼"))
        assertNull(FloorPicker.boundPrefix(locationPresets, "2号楼"))
        assertNull(FloorPicker.boundPrefix(locationPresets, "手写路线A"))
        assertEquals("HYZ-{code}", FloorPicker.templateForPrefix("HYZ-"))
    }

    @Test
    fun `选楼层带前缀_只填空值或换掉已有预设前缀_不动手写例外网络`() {
        assertEquals("HYZ-", FloorPicker.applyBoundPrefix("", "HYZ-", listOf("HYZ-", "HYX-")))
        assertEquals("HYZ-2501", FloorPicker.applyBoundPrefix("HYX-2501", "HYZ-", listOf("HYZ-", "HYX-")))
        assertEquals("HYZ-2501", FloorPicker.applyBoundPrefix("HYZ-2501", "HYZ-", listOf("HYZ-", "HYX-")))
        // 手写裸值 / 自定义名字不碰
        assertEquals("CUSTOM-2501", FloorPicker.applyBoundPrefix("CUSTOM-2501", "HYZ-", listOf("HYZ-", "HYX-")))
        assertEquals("2501", FloorPicker.applyBoundPrefix("2501", "HYZ-", listOf("HYZ-", "HYX-")))
        assertNull(SchoolPresets().prefixOf("1号楼"))
    }

    // ---------------------------------------------------------------- 1.22.0 一键预设 5 层楼

    @Test
    fun `一键预设5层楼_补齐1楼到5楼_已有项跳过_还能继续手加`() {
        val presets = SchoolPresetRules.addFloor(
            SchoolPresets(buildings = listOf("1号楼")),
            "1号楼",
            "3楼"
        ).presets
        val result = SchoolPresetRules.addPresetFloors(presets, "1号楼")
        assertNull(result.error)
        assertEquals(listOf("3楼", "1楼", "2楼", "4楼", "5楼"), result.presets.floorsOf("1号楼"))
        // 再点一次：1楼~5楼 全都有了 → 报错且不改动
        val again = SchoolPresetRules.addPresetFloors(result.presets, "1号楼")
        assertNotNull(again.error)
        assertTrue(again.error!!.contains("已经有"))
        assertEquals(result.presets, again.presets)
        // 预设后仍可手动加房间号
        val manual = SchoolPresetRules.addFloor(result.presets, "1号楼", "301")
        assertNull(manual.error)
        assertTrue("301" in manual.presets.floorsOf("1号楼"))
        // 不在这栋楼 / 不存在的楼栋
        assertTrue(SchoolPresetRules.addPresetFloors(presets, "").error!!.contains("先选楼栋"))
        assertTrue(SchoolPresetRules.addPresetFloors(presets, "2号楼").error!!.contains("没有「2号楼」"))
    }

    @Test
    fun `一键预设5层楼_超过每栋24个上限时报错不部分写入`() {
        val many = (21..24).map { "${it}楼" } + (1..17).map { "房间$it" }
        val presets = SchoolPresets(
            buildings = listOf("1号楼"),
            floorsByBuilding = mapOf("1号楼" to many)
        )
        assertEquals(21, many.size)
        val result = SchoolPresetRules.addPresetFloors(presets, "1号楼")
        assertTrue(result.error!!.contains("最多设 24 个"))
        assertEquals(presets, result.presets)
        assertEquals(listOf("1楼", "2楼", "3楼", "4楼", "5楼"), SchoolPresetRules.presetFloorNames())
    }

    // ---------------------------------------------------------------- 1.24.0 楼栋拖动排序

    @Test
    fun `重排楼栋_按拖出来的顺序_楼层和前缀绑定跟着楼栋走`() {
        val base = SchoolPresets(
            buildings = listOf("1号楼", "2号楼", "3号楼"),
            ssidPrefixes = listOf("HYZ-"),
            floorsByBuilding = mapOf("1号楼" to listOf("1楼", "2楼")),
            prefixByBuilding = mapOf("1号楼" to "HYZ-")
        )
        val reordered = SchoolPresetRules.reorderBuildings(base, listOf("3号楼", "1号楼", "2号楼"))
        assertEquals(listOf("3号楼", "1号楼", "2号楼"), reordered.buildings)
        // 楼层和前缀绑定挂的是楼栋名，换顺序不丢
        assertEquals(listOf("1楼", "2楼"), reordered.floorsOf("1号楼"))
        assertEquals("HYZ-", reordered.prefixOf("1号楼"))
    }

    @Test
    fun `重排楼栋_没提到的补末尾_认不出的忽略_重复只留第一次`() {
        val base = SchoolPresets(buildings = listOf("1号楼", "2号楼", "3号楼"))
        val reordered = SchoolPresetRules.reorderBuildings(
            base,
            listOf("3号楼", "9号楼", " 3号楼 ", "1号楼")
        )
        assertEquals(listOf("3号楼", "1号楼", "2号楼"), reordered.buildings)
        // 空清单 / 全认不出 → 原顺序保持不变，不会丢楼栋
        assertEquals(
            listOf("1号楼", "2号楼", "3号楼"),
            SchoolPresetRules.reorderBuildings(base, emptyList()).buildings
        )
        assertEquals(
            listOf("1号楼", "2号楼", "3号楼"),
            SchoolPresetRules.reorderBuildings(base, listOf("不存在")).buildings
        )
    }
}
