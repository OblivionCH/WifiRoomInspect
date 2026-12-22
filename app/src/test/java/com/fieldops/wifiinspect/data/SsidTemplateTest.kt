package com.fieldops.wifiinspect.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 按规律批量生成 SSID（1.15.0）。
 *
 * 这是要**一次写 16 个班**的东西：模板错了、缺分组没报、两个班算出同一个名字还照写，
 * 都会静默覆盖掉正确配置。所以错误行必须带原因且不产出 SSID。
 */
class SsidTemplateTest {

    private val r1 = RoomInfo("高一", "2601", "G1-01")
    private val r2 = RoomInfo("高一", "2602", "G1-02")
    private val r3 = RoomInfo("高二", "2501", "G2-01")
    private val r4 = RoomInfo("高一", "实验班", "C-01")
    private val groups = mapOf(
        "G1-01" to "3F",
        "G1-02" to "3F",
        "G2-01" to "2F"
    )

    private fun plan(template: String, rooms: List<RoomInfo>) =
        SsidTemplate.plan(template, rooms) { groups[it.id] }

    @Test
    fun `楼层加两位班序号_最常见的规律`() {
        val p = plan("HYZ-{floor}-{no}", listOf(r1, r2, r3))
        assertNull(p.templateError)
        assertEquals(listOf("HYZ-3F-01", "HYZ-3F-02", "HYZ-2F-01"), p.rows.map { it.ssid })
        assertTrue(p.hasWork)
    }

    @Test
    fun `班号原文_不补零序号_组内序号`() {
        assertEquals(listOf("HYZ-2601"), plan("HYZ-{code}", listOf(r1)).rows.map { it.ssid })
        assertEquals(listOf("HYZ-3F-1"), plan("HYZ-{floor}-{n}", listOf(r1)).rows.map { it.ssid })
        val idx = plan("R-{idx}-{i}", listOf(r1, r2))
        assertEquals(listOf("R-01-1", "R-02-2"), idx.rows.map { it.ssid })
    }

    @Test
    fun `班名里没有数字_用到班号的占位符时报错不拼半截`() {
        val p = plan("HYZ-{code}", listOf(r4))
        assertFalse(p.hasWork)
        assertNull(p.rows[0].ssid)
        assertTrue(p.rows[0].error!!.contains("没有班号数字"))
    }

    @Test
    fun `用到floor但班没设分组_报错不把null拼进去`() {
        val p = SsidTemplate.plan("HYZ-{floor}-{no}", listOf(r1)) { null }
        assertFalse(p.hasWork)
        assertTrue(p.rows[0].error!!.contains("还没设楼层"))
        assertNull(p.rows[0].ssid)
    }

    @Test
    fun `模板不含floor时_没设分组的班照样能生成`() {
        val p = SsidTemplate.plan("HYZ-{no}", listOf(r1)) { null }
        assertEquals("HYZ-01", p.rows[0].ssid)
    }

    @Test
    fun `不认识的占位符直接拦在模板层`() {
        val p = plan("HYZ-{room}-{no}", listOf(r1))
        assertNotNull(p.templateError)
        assertTrue(p.templateError!!.contains("{room}"))
        assertTrue(p.rows.isEmpty())
        assertFalse(p.hasWork)
    }

    @Test
    fun `空模板给示例提示而不是报错崩溃`() {
        val p = plan("   ", listOf(r1))
        assertTrue(p.templateError!!.contains(SsidTemplate.EXAMPLE))
        assertFalse(p.hasWork)
    }

    @Test
    fun `同一组两个班生成同一个SSID_两边都标错不写入`() {
        val p = plan("HYZ-{floor}", listOf(r1, r2, r3))
        assertTrue(p.rows[0].error!!.contains("重复"))
        assertTrue(p.rows[1].error!!.contains("重复"))
        assertEquals("HYZ-2F", p.rows[2].ssid) // 2F 只有一个班，不受影响
        assertEquals(1, p.validRows.size)
    }

    @Test
    fun `生成结果超过32字节_标错`() {
        val p = plan("A".repeat(31) + "-{n}", listOf(r1))
        assertFalse(p.hasWork)
        assertTrue(p.rows[0].error!!.contains("32 字节"))
    }

    @Test
    fun `部分行有错时_其余行照常可用`() {
        val p = plan("HYZ-{floor}-{no}", listOf(r1, r4))
        assertEquals(1, p.validRows.size)
        assertEquals("HYZ-3F-01", p.validRows[0].ssid)
        assertNotNull(p.rows[1].error)
        assertTrue(p.hasWork)
    }

    @Test
    fun `分组里暂时没有班_空列表预览不崩也不能写入`() {
        // 1.22.0：预设里还没班的空分组在「按规律设 WiFi」里会被选中 —— 预览 0 个班不能崩
        val p = SsidTemplate.plan("HYZ-{floor}-{no}", emptyList()) { groups[it.id] }
        assertNull(p.templateError)
        assertTrue(p.rows.isEmpty())
        assertFalse(p.hasWork)
    }

    @Test
    fun `整组都没设楼层_逐行报原因不崩溃`() {
        val p = SsidTemplate.plan("HYZ-{floor}-{no}", listOf(r1, r2)) { null }
        assertEquals(2, p.rows.size)
        assertTrue(p.rows.all { it.ssid == null && it.error!!.contains("还没设楼层") })
        assertFalse(p.hasWork)
    }

    // ------------------------------------------------- 全部楼层分组 + {p}{b}{f}（1.35.0）

    private val presets = SchoolPresets(
        buildings = listOf("1号楼", "2号楼"),
        ssidPrefixes = listOf("HYZ-", "EST-"),
        floorsByBuilding = mapOf(
            "1号楼" to listOf("2层", "3层"),
            "2号楼" to listOf("1层")
        ),
        prefixByBuilding = mapOf("1号楼" to "HYZ-", "2号楼" to "EST-")
    )
    private val c1 = RoomInfo("高一", "2601", "C-01") // 1号楼 2层
    private val c2 = RoomInfo("高一", "2602", "C-02") // 1号楼 2层
    private val c3 = RoomInfo("高二", "2501", "C-03") // 1号楼 3层
    private val c4 = RoomInfo("高三", "2401", "C-04") // 2号楼 1层
    private val cGroups = mapOf(
        "C-01" to "1号楼 2层",
        "C-02" to "1号楼 2层",
        "C-03" to "1号楼 3层",
        "C-04" to "2号楼 1层"
    )

    /** 「全部楼层分组」口径：设了分组的班跨楼栋一起套模板。 */
    private fun planAll(template: String, rooms: List<RoomInfo>) =
        SsidTemplate.plan(template, rooms, presets) { cGroups[it.id] }

    @Test
    fun `前缀加楼层加序号_跨楼栋一次生成_序号按楼层重开`() {
        val p = planAll("{p}{f}-{idx}", listOf(c1, c2, c3, c4))
        assertNull(p.templateError)
        assertEquals(
            listOf("HYZ-2层-01", "HYZ-2层-02", "HYZ-3层-01", "EST-1层-01"),
            p.rows.map { it.ssid }
        )
        assertTrue(p.hasWork)
    }

    @Test
    fun `b占位符_拆出各班自己的楼栋名`() {
        assertEquals(
            listOf("1号楼-01", "2号楼-01"),
            planAll("{b}-{idx}", listOf(c1, c4)).rows.map { it.ssid }
        )
    }

    @Test
    fun `手写路线拆不出楼栋_b和p都报错不写入`() {
        val route = RoomInfo("高一", "实验班", "R-01")
        val g = mapOf("R-01" to "东楼梯")
        val p = SsidTemplate.plan("{p}-{f}-{idx}", listOf(route), presets) { g[it.id] }
        assertTrue(p.rows[0].error!!.contains("拆不出楼栋"))
        val p2 = SsidTemplate.plan("{b}-{idx}", listOf(route), presets) { g[it.id] }
        assertTrue(p2.rows[0].error!!.contains("拆不出楼栋"))
        assertNull(p2.rows[0].ssid)
    }

    @Test
    fun `只设了楼栋没设楼层_f报错_floor和b照常可用`() {
        val only = RoomInfo("高一", "2601", "O-01")
        val g = mapOf("O-01" to "1号楼")
        val pf = SsidTemplate.plan("{f}", listOf(only), presets) { g[it.id] }
        assertTrue(pf.rows[0].error!!.contains("只设了楼栋"))
        assertNull(pf.rows[0].ssid)
        val pb = SsidTemplate.plan("{b}-{idx}", listOf(only), presets) { g[it.id] }
        assertEquals("1号楼-01", pb.rows[0].ssid)
    }

    @Test
    fun `楼栋没绑前缀_p逐行报错_其他占位符不受影响`() {
        val unbound = SchoolPresets(
            buildings = listOf("1号楼", "2号楼"),
            ssidPrefixes = listOf("HYZ-"),
            prefixByBuilding = mapOf("1号楼" to "HYZ-") // 2号楼没绑
        )
        val g = mapOf("C-01" to "1号楼 2层", "C-04" to "2号楼 1层")
        val p = SsidTemplate.plan(
            "{p}{f}-{idx}",
            listOf(c1, c4),
            unbound
        ) { g[it.id] }
        assertEquals("HYZ-2层-01", p.rows[0].ssid)
        assertTrue(p.rows[1].error!!.contains("没绑 SSID 前缀"))
        assertNull(p.rows[1].ssid)
        assertTrue(p.hasWork) // 部分行可用照常写入
    }
}
