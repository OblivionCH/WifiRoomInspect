package com.fieldops.wifiinspect.data

import org.junit.Assert.assertEquals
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
}
