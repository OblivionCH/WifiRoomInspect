package com.fieldops.wifiinspect.data

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 选班自动连 WiFi 的判定。
 *
 * 每条"不连"的例外对应一次现场讨厌的多余操作（多弹系统框）或者一次该连没连。
 * 1.19.0 起「没绑 SSID 的班要先把 App 自己的连接断掉」也在这里钉住。
 */
class AutoWifiPolicyTest {

    private fun decide(
        enabled: Boolean = true,
        supported: Boolean = true,
        currentWeek: Boolean = true,
        connecting: Boolean = false,
        expected: String? = "HYZ-2501",
        current: String? = "HYZ-2502",
        appLinked: String? = null
    ) = AutoWifiPolicy.decide(enabled, supported, currentWeek, connecting, expected, current, appLinked)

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
        // 开关关掉只影响「自动连」，不影响「没绑 SSID 要断开 App 自己的连接」
        assertEquals(AutoWifiPolicy.Decision.DISABLED, decide(enabled = false, expected = "HYZ-2501"))
    }

    @Test
    fun `没绑过 SSID 的班不连`() {
        assertEquals(AutoWifiPolicy.Decision.NO_TARGET, decide(expected = null))
        assertEquals(AutoWifiPolicy.Decision.NO_TARGET, decide(expected = "  "))
        // 没绑 SSID 也不受自动连开关影响：没东西可放就只是不连
        assertEquals(AutoWifiPolicy.Decision.NO_TARGET, decide(enabled = false, expected = null))
    }

    @Test
    fun `没绑 SSID 但 App 还挂着连接就先断开`() {
        // 进没绑 SSID 的班：App 之前那条 specifier 连接还在 → 先放掉，等用户手动连
        assertEquals(
            AutoWifiPolicy.Decision.RELEASE,
            decide(expected = null, current = "HYZ-2501", appLinked = "HYZ-2501")
        )
        // 开关关着 / 系统不支持 / 历史周只读也一样要放掉（断开不是自动连）
        assertEquals(
            AutoWifiPolicy.Decision.RELEASE,
            decide(enabled = false, expected = null, appLinked = "HYZ-2501")
        )
        assertEquals(
            AutoWifiPolicy.Decision.RELEASE,
            decide(supported = false, expected = null, appLinked = "HYZ-2501")
        )
        assertEquals(
            AutoWifiPolicy.Decision.RELEASE,
            decide(currentWeek = false, expected = null, appLinked = "HYZ-2501")
        )
    }

    @Test
    fun `没绑 SSID 但连接中也要先取消`() {
        // 上一次连接还挂着（系统框没落定）也要取消，不能让用户一直等 / 点了没反应
        assertEquals(
            AutoWifiPolicy.Decision.RELEASE,
            decide(expected = null, connecting = true)
        )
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
