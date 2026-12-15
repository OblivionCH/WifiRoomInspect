package com.fieldops.wifiinspect.data

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 「进班自动测速并归档」的判定（1.14.0）。
 *
 * 这个判定决定的是**要不要替用户花 10 秒测速、要不要覆盖一张截图**，
 * 判错一次就是一次白等或者一次不可撤销的覆盖，所以每条分支都钉住。
 */
class AutoInspectPolicyTest {

    private fun decide(
        enabled: Boolean = true,
        currentWeek: Boolean = true,
        busy: Boolean = false,
        running: Boolean = false,
        expectedSsid: String? = "HYZ-2501",
        connectedSsid: String? = "HYZ-2501",
        hasNet: Boolean = false,
        hasShot: Boolean = false
    ) = AutoInspectPolicy.decide(
        enabled, currentWeek, busy, running, expectedSsid, connectedSsid, hasNet, hasShot
    )

    @Test
    fun `什么都没做过_连对了本班网_就开始测试并准备归档`() {
        assertEquals(AutoInspectPolicy.Decision.TEST_AND_ARCHIVE, decide())
    }

    @Test
    fun `已有归档截图但没测速_只补测速不覆盖那张图`() {
        assertEquals(AutoInspectPolicy.Decision.TEST_ONLY, decide(hasShot = true))
    }

    @Test
    fun `测过速但没截图_不重测只把现有结果归档`() {
        assertEquals(AutoInspectPolicy.Decision.ARCHIVE_ONLY, decide(hasNet = true))
    }

    @Test
    fun `测过也归档了_什么都不做`() {
        assertEquals(AutoInspectPolicy.Decision.ALREADY_DONE, decide(hasNet = true, hasShot = true))
    }

    @Test
    fun `开关关掉就不自动测`() {
        assertEquals(AutoInspectPolicy.Decision.DISABLED, decide(enabled = false))
    }

    @Test
    fun `翻历史周只读_不测也不归档`() {
        assertEquals(AutoInspectPolicy.Decision.READ_ONLY, decide(currentWeek = false))
    }

    @Test
    fun `正在测或正在写盘_不重复发起`() {
        assertEquals(AutoInspectPolicy.Decision.BUSY, decide(running = true))
        assertEquals(AutoInspectPolicy.Decision.BUSY, decide(busy = true))
    }

    @Test
    fun `这个班没登记过 WiFi_不自动测`() {
        assertEquals(AutoInspectPolicy.Decision.NOT_BOUND, decide(expectedSsid = null))
        assertEquals(AutoInspectPolicy.Decision.NOT_BOUND, decide(expectedSsid = "  "))
    }

    @Test
    fun `当前连的不是本班_WiFi_不测_别产出假数据`() {
        assertEquals(
            AutoInspectPolicy.Decision.NOT_CONNECTED,
            decide(connectedSsid = "HYZ-2503")
        )
    }

    @Test
    fun `读不到当前网络名也按没连对处理`() {
        assertEquals(AutoInspectPolicy.Decision.NOT_CONNECTED, decide(connectedSsid = null))
        assertEquals(AutoInspectPolicy.Decision.NOT_CONNECTED, decide(connectedSsid = " "))
    }

    @Test
    fun `SSID 大小写和首尾空白不算连错`() {
        assertEquals(
            AutoInspectPolicy.Decision.TEST_AND_ARCHIVE,
            decide(expectedSsid = "HYZ-2501", connectedSsid = " hyz-2501 ")
        )
    }
}
