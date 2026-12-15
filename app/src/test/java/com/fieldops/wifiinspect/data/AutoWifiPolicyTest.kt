package com.fieldops.wifiinspect.data

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 选班自动连 WiFi 的判定。
 *
 * 每条"不连"的例外对应一次现场讨厌的多余操作（多弹系统框）或者一次该连没连。
 */
class AutoWifiPolicyTest {

    private fun decide(
        enabled: Boolean = true,
        supported: Boolean = true,
        currentWeek: Boolean = true,
        connecting: Boolean = false,
        expected: String? = "HYZ-2501",
        current: String? = "HYZ-2502"
    ) = AutoWifiPolicy.decide(enabled, supported, currentWeek, connecting, expected, current)

    @Test
    fun `连着别的班就自动切过去`() {
        assertEquals(AutoWifiPolicy.Decision.CONNECT, decide())
    }

    @Test
    fun `没连 WiFi 时也发起连接`() {
        assertEquals(AutoWifiPolicy.Decision.CONNECT, decide(current = null))
        assertEquals(AutoWifiPolicy.Decision.CONNECT, decide(current = "   "))
    }

    @Test
    fun `已经连着本班的网就不再打扰`() {
        assertEquals(AutoWifiPolicy.Decision.ALREADY_ON, decide(current = "HYZ-2501"))
        // SSID 大小写、首尾空白的差异不算换了网（和串网判定同一套宽松口径）
        assertEquals(AutoWifiPolicy.Decision.ALREADY_ON, decide(current = " hyz-2501 "))
    }

    @Test
    fun `读不到当前网络名时照常去连`() {
        // 读不到名字多半是没给定位权限或被 ROM 屏蔽，不代表已经连对了
        assertEquals(AutoWifiPolicy.Decision.CONNECT, decide(current = null))
    }

    @Test
    fun `开关关掉就不连`() {
        assertEquals(AutoWifiPolicy.Decision.DISABLED, decide(enabled = false))
        // 开关优先级最高：哪怕别的条件也满足，关掉就是不动
        assertEquals(AutoWifiPolicy.Decision.DISABLED, decide(enabled = false, expected = null))
    }

    @Test
    fun `没绑过 SSID 的班不连`() {
        assertEquals(AutoWifiPolicy.Decision.NO_TARGET, decide(expected = null))
        assertEquals(AutoWifiPolicy.Decision.NO_TARGET, decide(expected = "  "))
    }

    @Test
    fun `历史周只读时不连`() {
        assertEquals(AutoWifiPolicy.Decision.READ_ONLY, decide(currentWeek = false))
    }

    @Test
    fun `系统不支持时不去试`() {
        assertEquals(AutoWifiPolicy.Decision.UNSUPPORTED, decide(supported = false))
    }

    @Test
    fun `正在连的时候不重复发起`() {
        assertEquals(AutoWifiPolicy.Decision.BUSY, decide(connecting = true))
    }
}
