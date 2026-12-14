package com.fieldops.wifiinspect.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 巡检结论的判定。
 *
 * 这八个值决定了界面上 48 个格子是什么颜色、飞书里写什么字、状态图画成什么。
 * 错一档的后果不是"不好看"，而是**该去现场的班被标成绿的了** ——
 * 尤其「串网」这一档：网通、速度也达标，但测的根本不是这个班。
 */
class RoomVerdictTest {

    // ---------------------------------------------------------------- 基础八档

    @Test
    fun `什么都没有就是未测`() {
        assertEquals(RoomVerdict.NOT_TESTED, RoomVerdicts.of(null))
        assertEquals(RoomVerdict.NOT_TESTED, RoomVerdicts.of(record()))
    }

    @Test
    fun `人工标记的无信号盖过一切`() {
        // 连不上 AP 的班不会有测速记录，但万一用户先测了后来 AP 坏了，
        // 标记仍然要优先 —— 这一趟确实没测成
        val record = record(net = net(normal = true), shots = 1, mark = RoomMarks.NO_SIGNAL)
        assertEquals(RoomVerdict.NO_SIGNAL, RoomVerdicts.of(record, "HYZ-2501", "HYZ-2501"))
    }

    @Test
    fun `只导了截图没测速`() {
        assertEquals(RoomVerdict.ARCHIVED_ONLY, RoomVerdicts.of(record(shots = 1)))
    }

    @Test
    fun `连上了 AP 但公网不通`() {
        val record = record(net = net(online = false), shots = 1)
        assertEquals(RoomVerdict.OFFLINE, RoomVerdicts.of(record, "HYZ-2501", "HYZ-2501"))
    }

    @Test
    fun `网通但连的是别的班的 AP`() {
        // 速度样样达标，但 SSID 对不上 —— 这是唯一会产出假数据的一档
        val record = record(net = net(normal = true), shots = 1)
        assertEquals(
            RoomVerdict.SSID_MISMATCH,
            RoomVerdicts.of(record, expectedSsid = "HYZ-2501", connectedSsid = "HYZ-2503")
        )
    }

    @Test
    fun `通了但不达标算网络差`() {
        // online 但 normal 为 false：延时超 400ms 或下行低于 2Mbps
        val record = record(net = net(online = true, normal = false), shots = 1)
        assertEquals(RoomVerdict.SLOW, RoomVerdicts.of(record, "HYZ-2501", "HYZ-2501"))
    }

    @Test
    fun `测了但没归档`() {
        // 网好、达标、SSID 也对，唯独没留下归档图
        val record = record(net = net(normal = true), shots = 0)
        assertEquals(RoomVerdict.TESTED_ONLY, RoomVerdicts.of(record, "HYZ-2501", "HYZ-2501"))
    }

    @Test
    fun `全齐就是正常`() {
        val record = record(net = net(normal = true), shots = 1)
        assertEquals(RoomVerdict.OK, RoomVerdicts.of(record, "HYZ-2501", "HYZ-2501"))
    }

    // ---------------------------------------------------------------- 优先级

    @Test
    fun `断网优先于串网`() {
        // 连着错的 AP 且公网不通时报"连不上"，更贴近现场先看到的现象
        val record = record(net = net(online = false), shots = 1)
        assertEquals(
            RoomVerdict.OFFLINE,
            RoomVerdicts.of(record, expectedSsid = "HYZ-2501", connectedSsid = "HYZ-2503")
        )
    }

    @Test
    fun `没测过就不判串网`() {
        // 没有测速记录时传了 SSID 也不该冒出一个"串网"
        assertEquals(
            RoomVerdict.NOT_TESTED,
            RoomVerdicts.of(record(), expectedSsid = "HYZ-2501", connectedSsid = "HYZ-2503")
        )
    }

    // ---------------------------------------------------------------- SSID 比对

    @Test
    fun `任一侧为空都不算串网`() {
        // 没有基准就无从判断，交给「未登记WiFi」标记，不要误报成串网
        assertFalse(RoomVerdicts.isMismatch(null, "HYZ-2501"))
        assertFalse(RoomVerdicts.isMismatch("HYZ-2501", null))
        assertFalse(RoomVerdicts.isMismatch("", "HYZ-2501"))
        assertFalse(RoomVerdicts.isMismatch("   ", "HYZ-2501"))
    }

    @Test
    fun `空值不算匹配`() {
        // 和"不算串网"是两个问题：没有 SSID 的格子不该被高亮成"核对通过"
        assertFalse(RoomVerdicts.ssidMatches(null, "HYZ-2501"))
        assertFalse(RoomVerdicts.ssidMatches("HYZ-2501", null))
    }

    @Test
    fun `大小写和空格差异不算串网`() {
        assertTrue(RoomVerdicts.ssidMatches("HYZ-2501", "hyz-2501"))
        // 现场录入时多打一个空格，比真有两个只差空格的热点常见得多
        assertTrue(RoomVerdicts.ssidMatches("HYZ-2501 ", "HYZ-2501"))
        assertFalse(RoomVerdicts.ssidMatches("HYZ-2501", "HYZ-2503"))
        assertTrue(RoomVerdicts.isMismatch("HYZ-2501", "HYZ-2503"))
        assertFalse(RoomVerdicts.isMismatch("HYZ-2501 ", "hyz-2501"))
    }

    @Test
    fun `翻历史周时不传当前 SSID 就不会误判串网`() {
        // 拿今天连的网去判上周有没有串网，只会得出错误结论
        val record = record(net = net(normal = true), shots = 1)
        assertEquals(RoomVerdict.OK, RoomVerdicts.of(record, expectedSsid = "HYZ-2501", connectedSsid = null))
    }

    // ---------------------------------------------------------------- 附加标记

    @Test
    fun `测过但没登记应连 WiFi 时给标记`() {
        val flags = RoomVerdicts.flags(record(net = net(normal = true), shots = 1), expectedSsid = null)
        assertTrue(RoomFlag.SSID_UNBOUND in flags)
    }

    @Test
    fun `还没测的班不报未登记`() {
        // 还没开始，不是配置缺失
        val flags = RoomVerdicts.flags(record(), expectedSsid = null)
        assertFalse(RoomFlag.SSID_UNBOUND in flags)
    }

    @Test
    fun `信号弱单独一个标记不影响结论`() {
        val record = record(net = net(normal = true, rssi = -85), shots = 1)
        assertEquals(RoomVerdict.OK, RoomVerdicts.of(record, "HYZ-2501", "HYZ-2501"))
        assertTrue(RoomFlag.WEAK_SIGNAL in RoomVerdicts.flags(record, "HYZ-2501"))
    }

    @Test
    fun `信号正常不给标记`() {
        val record = record(net = net(normal = true, rssi = -55), shots = 1)
        assertTrue(RoomVerdicts.flags(record, "HYZ-2501").isEmpty())
    }

    @Test
    fun `旧数据没有 rssi 也不报信号弱`() {
        val record = record(net = net(normal = true, rssi = null), shots = 1)
        assertFalse(RoomFlag.WEAK_SIGNAL in RoomVerdicts.flags(record, "HYZ-2501"))
    }

    // ---------------------------------------------------------------- 工具

    private fun net(
        online: Boolean = true,
        normal: Boolean = true,
        rssi: Int? = null
    ): NetSnapshot = NetSnapshot(
        latencyMs = 23,
        downMbps = 86.4,
        online = online,
        normal = normal,
        testedAt = 1_700_000_000_000L,
        rssi = rssi
    )

    private fun record(
        net: NetSnapshot? = null,
        shots: Int = 0,
        mark: String? = null
    ): RoomRecord = RoomRecord(
        grade = "高二",
        id = "2501",
        status = null,
        updatedAt = 0L,
        shots = List(shots) { ShotRecord("2026-12-14_2501_$it.png", 0L, 1L) },
        net = net,
        mark = mark
    )
}
