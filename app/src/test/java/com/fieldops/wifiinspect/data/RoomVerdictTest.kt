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
 *
 * 1.20.0 起「串网」只认**测速时落盘的实测 SSID**（`record.net.ssid`）：
 * 手机连着别的班的网准备去测下一个班，已经测好的班不该整片变橙。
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
        val record = record(net = net(normal = true, ssid = "HYZ-2501"), shots = 1, mark = RoomMarks.NO_SIGNAL)
        assertEquals(RoomVerdict.NO_SIGNAL, RoomVerdicts.of(record, "HYZ-2501"))
    }

    @Test
    fun `只导了截图没测速`() {
        assertEquals(RoomVerdict.ARCHIVED_ONLY, RoomVerdicts.of(record(shots = 1)))
    }

    @Test
    fun `正在截图归档时_结论按归档完成后的值算`() {
        // 测了没归档的班点「截图归档」：图里的结论必须是存完之后的「正常」，
        // 不能把归档前一瞬的「已测未归档」印进证据图里
        val record = record(net = net(normal = true, ssid = "HYZ-2501"))
        assertEquals(RoomVerdict.TESTED_ONLY, RoomVerdicts.of(record, "HYZ-2501"))
        assertEquals(RoomVerdict.OK, RoomVerdicts.of(record, "HYZ-2501", archivingShot = true))

        // 没测过就手点「截图归档」：存完之后是「已归档未测」
        assertEquals(RoomVerdict.NOT_TESTED, RoomVerdicts.of(record()))
        assertEquals(RoomVerdict.ARCHIVED_ONLY, RoomVerdicts.of(record(), archivingShot = true))

        // 串网 / 网络差 / 无信号不因归档中而洗白 —— 证据没变，结论就不能变
        assertEquals(
            RoomVerdict.SSID_MISMATCH,
            RoomVerdicts.of(record(net = net(normal = true, ssid = "HYZ-2503")), "HYZ-2501", archivingShot = true)
        )
        assertEquals(
            RoomVerdict.SLOW,
            RoomVerdicts.of(record(net = net(normal = false, ssid = "HYZ-2501")), "HYZ-2501", archivingShot = true)
        )
        assertEquals(
            RoomVerdict.NO_SIGNAL,
            RoomVerdicts.of(record(net = net(), shots = 1, mark = RoomMarks.NO_SIGNAL), "HYZ-2501", archivingShot = true)
        )
    }

    @Test
    fun `连上了 AP 但公网不通`() {
        val record = record(net = net(online = false, ssid = "HYZ-2501"), shots = 1)
        assertEquals(RoomVerdict.OFFLINE, RoomVerdicts.of(record, "HYZ-2501"))
    }

    @Test
    fun `网通但测速时连的是别的班的 AP`() {
        // 速度样样达标，但落盘的实测 SSID 对不上 —— 这是唯一会产出假数据的一档
        val record = record(net = net(normal = true, ssid = "HYZ-2503"), shots = 1)
        assertEquals(
            RoomVerdict.SSID_MISMATCH,
            RoomVerdicts.of(record, expectedSsid = "HYZ-2501")
        )
    }

    @Test
    fun `通了但不达标算网络差`() {
        // online 但 normal 为 false：延时超 400ms 或下行低于 2Mbps
        val record = record(net = net(online = true, normal = false, ssid = "HYZ-2501"), shots = 1)
        assertEquals(RoomVerdict.SLOW, RoomVerdicts.of(record, "HYZ-2501"))
    }

    @Test
    fun `测了但没归档`() {
        // 网好、达标、SSID 也对，唯独没留下归档图
        val record = record(net = net(normal = true, ssid = "HYZ-2501"), shots = 0)
        assertEquals(RoomVerdict.TESTED_ONLY, RoomVerdicts.of(record, "HYZ-2501"))
    }

    @Test
    fun `全齐就是正常`() {
        val record = record(net = net(normal = true, ssid = "HYZ-2501"), shots = 1)
        assertEquals(RoomVerdict.OK, RoomVerdicts.of(record, "HYZ-2501"))
    }

    // ---------------------------------------------------------------- 优先级

    @Test
    fun `断网优先于串网`() {
        // 当次测速连着错的 AP 且公网不通时报"连不上"，更贴近现场先看到的现象
        val record = record(net = net(online = false, ssid = "HYZ-2503"), shots = 1)
        assertEquals(
            RoomVerdict.OFFLINE,
            RoomVerdicts.of(record, expectedSsid = "HYZ-2501")
        )
    }

    @Test
    fun `没测过就不判串网`() {
        // 没有测速记录就没有实测 SSID，不该冒出一个"串网"
        assertEquals(
            RoomVerdict.NOT_TESTED,
            RoomVerdicts.of(record(), expectedSsid = "HYZ-2501")
        )
    }

    @Test
    fun `现在连着别的班网_已测好的班仍然是正常`() {
        // 1.20.0：准备去测下一个班时手机当然连着别的 AP；这不能把 47 个
        // 当时连对网测好的班全标成橙色「串网」—— 判定只看记录里测速那一刻的 SSID
        val record = record(net = net(normal = true, ssid = "HYZ-2501"), shots = 1)
        assertEquals(RoomVerdict.OK, RoomVerdicts.of(record, "HYZ-2501"))
    }

    @Test
    fun `旧记录没落盘实测SSID_判不出串网_不能凭空指控`() {
        // 1.11.0 之前的记录没有 net.ssid，没有证据就不下"串网"结论
        val record = record(net = net(normal = true, ssid = null), shots = 1)
        assertEquals(RoomVerdict.OK, RoomVerdicts.of(record, "HYZ-2501"))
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
        val record = record(net = net(normal = true, rssi = -85, ssid = "HYZ-2501"), shots = 1)
        assertEquals(RoomVerdict.OK, RoomVerdicts.of(record, "HYZ-2501"))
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
        rssi: Int? = null,
        ssid: String? = null
    ): NetSnapshot = NetSnapshot(
        latencyMs = 23,
        downMbps = 86.4,
        online = online,
        normal = normal,
        testedAt = 1_700_000_000_000L,
        rssi = rssi,
        ssid = ssid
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
