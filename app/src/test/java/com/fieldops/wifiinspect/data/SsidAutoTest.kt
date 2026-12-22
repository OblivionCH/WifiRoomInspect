package com.fieldops.wifiinspect.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 自动推导 SSID（1.36.0）：楼栋绑定前缀 + 楼层数字 + 楼层内序号。
 *
 * 守的口径（用户拍板）：
 * - 楼栋、楼层预设好了，没手动填的班自动得出 `前缀-楼层-序号`（例：惟勤楼绑 `WQin`，4楼第4个班 → `WQin-4-4`）；
 * - 序号按**班级清单顺序**在「同一前缀 + 同一楼层」里数，每层重开；
 * - 推不出来（手写路线 / 没绑前缀 / 只设楼栋没设楼层 / 楼层读不出唯一数字）就不给值，不瞎拼；
 * - 手动值优先，清空手动值回到自动。
 */
class SsidAutoTest {

    private val presets = SchoolPresets(
        buildings = listOf("惟勤楼", "弘毅楼", "甲楼", "乙楼", "实验楼"),
        ssidPrefixes = listOf("WQin", "HY-", "ABC-"),
        floorsByBuilding = mapOf(
            "惟勤楼" to listOf("3楼", "4楼"),
            "弘毅楼" to listOf("4楼"),
            "甲楼" to listOf("4楼"),
            "乙楼" to listOf("4楼"),
            "实验楼" to listOf("东", "4楼5间")
        ),
        prefixByBuilding = mapOf(
            "惟勤楼" to "WQin",
            "弘毅楼" to "HY-",
            "甲楼" to "ABC-",
            "乙楼" to "ABC-"
            // 实验楼故意不绑前缀
        )
    )

    private fun room(label: String, id: String) = RoomInfo("高一", label, id)

    @Test
    fun `惟勤楼4楼第4个班_前缀楼层序号`() {
        val rooms = listOf(
            room("2601", "A1"), room("2602", "A2"),
            room("2603", "A3"), room("2604", "A4")
        )
        val groups = mapOf(
            "A1" to "惟勤楼 4楼", "A2" to "惟勤楼 4楼",
            "A3" to "惟勤楼 4楼", "A4" to "惟勤楼 4楼"
        )
        val out = SsidAuto.derive(rooms, groups, presets)
        assertEquals(
            listOf("WQin-4-1", "WQin-4-2", "WQin-4-3", "WQin-4-4"),
            rooms.map { out[it.id] }
        )
    }

    @Test
    fun `序号按楼层重开_前缀尾部短横不重复拼`() {
        val rooms = listOf(
            room("2601", "B1"), // 惟勤楼 3楼 第1个
            room("2602", "B2"), // 惟勤楼 3楼 第2个
            room("2603", "B3"), // 惟勤楼 4楼 第1个
            room("2604", "B4")  // 弘毅楼 4楼 第1个（前缀 HY- 自带 -）
        )
        val groups = mapOf(
            "B1" to "惟勤楼 3楼", "B2" to "惟勤楼 3楼",
            "B3" to "惟勤楼 4楼", "B4" to "弘毅楼 4楼"
        )
        val out = SsidAuto.derive(rooms, groups, presets)
        assertEquals(
            listOf("WQin-3-1", "WQin-3-2", "WQin-4-1", "HY-4-1"),
            rooms.map { out[it.id] }
        )
    }

    @Test
    fun `不同楼栋绑同一前缀又同层_序号接着数不撞号`() {
        val rooms = listOf(room("2601", "C1"), room("2602", "C2"), room("2603", "C3"))
        val groups = mapOf(
            "C1" to "甲楼 4楼", "C2" to "乙楼 4楼", "C3" to "甲楼 4楼"
        )
        val out = SsidAuto.derive(rooms, groups, presets)
        assertEquals(listOf("ABC-4-1", "ABC-4-2", "ABC-4-3"), rooms.map { out[it.id] })
    }

    @Test
    fun `推不出的班不给值_手写路线_没绑前缀_只设楼栋`() {
        val rooms = listOf(
            room("2601", "D1"), // 手写路线
            room("2602", "D2"), // 楼栋没绑前缀
            room("2603", "D3"), // 只设了楼栋
            room("2604", "D4")  // 没设分组
        )
        val groups = mapOf(
            "D1" to "东楼梯",
            "D2" to "实验楼 东",
            "D3" to "惟勤楼"
        )
        val out = SsidAuto.derive(rooms, groups, presets)
        assertTrue(out.isEmpty())
    }

    @Test
    fun `楼层读不出唯一数字_推不出`() {
        // 东 → 没有数字；4楼5间 → 两段数字，不知道取哪个
        val rooms = listOf(room("2601", "E1"), room("2602", "E2"))
        val groups = mapOf("E1" to "实验楼 东", "E2" to "实验楼 4楼5间")
        // 实验楼本身没绑前缀，这里换成绑了前缀的楼验证「楼层读不出」
        val bound = presets.copy(prefixByBuilding = presets.prefixByBuilding + ("实验楼" to "EST"))
        val out = SsidAuto.derive(rooms, groups, bound)
        assertTrue(out.isEmpty())
    }

    @Test
    fun `楼层数字提取_4楼4层4F4都认`() {
        assertEquals("4", SsidAuto.floorNumberOf("4楼"))
        assertEquals("4", SsidAuto.floorNumberOf("4层"))
        assertEquals("4", SsidAuto.floorNumberOf("4F"))
        assertEquals("4", SsidAuto.floorNumberOf("4"))
        assertNull(SsidAuto.floorNumberOf("东"))
        assertNull(SsidAuto.floorNumberOf("4楼5间"))
        assertNull(SsidAuto.floorNumberOf(null))
    }

    @Test
    fun `手动值优先_空手动回自动`() {
        assertEquals("G-Self", SsidAuto.effective("G-Self", "WQin-4-4"))
        assertEquals("WQin-4-4", SsidAuto.effective(null, "WQin-4-4"))
        assertEquals("WQin-4-4", SsidAuto.effective("", "WQin-4-4"))
        assertEquals("WQin-4-4", SsidAuto.effective("   ", "WQin-4-4"))
        assertNull(SsidAuto.effective(null, null))
    }

    @Test
    fun `空预设或空分组_不推导`() {
        val rooms = listOf(room("2601", "F1"))
        assertTrue(SsidAuto.derive(rooms, mapOf("F1" to "惟勤楼 4楼"), SchoolPresets()).isEmpty())
        assertTrue(SsidAuto.derive(rooms, emptyMap(), presets).isEmpty())
        assertTrue(SsidAuto.derive(emptyList(), mapOf("F1" to "惟勤楼 4楼"), presets).isEmpty())
    }
}
