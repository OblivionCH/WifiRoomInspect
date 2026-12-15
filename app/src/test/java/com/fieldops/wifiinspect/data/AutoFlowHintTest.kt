package com.fieldops.wifiinspect.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「自动流程为什么没跑」的原因提示（1.15.0）。
 *
 * 优先级是这里的关键：缺权限和连错网同时存在时，必须先说"读不到当前 WiFi 名"
 * （因为那一刻根本判不出连没连对）；已经连对时不该再提权限的事。
 */
class AutoFlowHintTest {

    private fun hint(
        currentWeek: Boolean = true,
        autoConnect: Boolean = true,
        autoInspect: Boolean = true,
        supported: Boolean = true,
        nearbyGranted: Boolean = true,
        connecting: Boolean = false,
        running: Boolean = false,
        connected: Boolean = true,
        currentSsid: String? = "HYZ-2501",
        needsPermission: Boolean = false,
        locationOff: Boolean = false,
        expectedSsid: String? = "HYZ-2501",
        hasNet: Boolean = false,
        hasShot: Boolean = false
    ) = AutoFlowHint.of(
        AutoFlowHint.Input(
            currentWeek, autoConnect, autoInspect, supported, nearbyGranted, connecting, running,
            connected, currentSsid, needsPermission, locationOff, expectedSsid, hasNet, hasShot
        )
    )

    @Test
    fun `连对了本班网_自动开关都开着_没什么要提示的`() {
        assertNull(hint())
    }

    @Test
    fun `历史周只读不提示`() {
        assertNull(hint(currentWeek = false, expectedSsid = null, currentSsid = null, connected = false))
    }

    @Test
    fun `正在测速或正在连时不提示`() {
        assertNull(hint(running = true, expectedSsid = null))
        assertNull(hint(connecting = true, expectedSsid = null))
    }

    @Test
    fun `两个自动开关都关_说明是关了不是坏了`() {
        val h = hint(autoConnect = false, autoInspect = false)!!
        assertFalse(h.blocked)
        assertTrue(h.text.contains("都关闭"))
        assertEquals(AutoFlowHint.Action.NONE, h.action)
    }

    @Test
    fun `没设本班SSID_给手动设置入口`() {
        val h = hint(expectedSsid = null, currentSsid = null, connected = false)!!
        assertTrue(h.blocked)
        assertEquals(AutoFlowHint.Action.EDIT_SSID, h.action)
        assertEquals("手动设置", h.actionLabel)
        assertTrue(h.text.contains("还没设置本班 WiFi"))
    }

    @Test
    fun `已连WiFi但缺定位权限_给授权按钮`() {
        val h = hint(currentSsid = null, needsPermission = true)!!
        assertTrue(h.blocked)
        assertEquals(AutoFlowHint.Action.REQUEST_LOCATION, h.action)
        assertTrue(h.text.contains("定位权限"))
    }

    @Test
    fun `定位总开关关着_带去打开定位`() {
        val h = hint(currentSsid = null, locationOff = true)!!
        assertEquals(AutoFlowHint.Action.OPEN_LOCATION_SETTINGS, h.action)
        assertTrue(h.text.contains("定位总开关"))
    }

    @Test
    fun `ROM屏蔽读不到网络名_不给假按钮只说明`() {
        val h = hint(currentSsid = null)!!
        assertTrue(h.blocked)
        assertEquals(AutoFlowHint.Action.NONE, h.action)
        assertTrue(h.text.contains("系统没返回"))
    }

    @Test
    fun `缺附近的设备权限_挡住自动连_给去授权`() {
        val h = hint(nearbyGranted = false, currentSsid = null, connected = false)!!
        assertTrue(h.blocked)
        assertEquals(AutoFlowHint.Action.REQUEST_NEARBY, h.action)
        assertEquals("去授权", h.actionLabel)
        assertTrue(h.text.contains("附近的设备"))
    }

    @Test
    fun `已经连着本班网时_不再提附近的设备权限`() {
        assertNull(hint(nearbyGranted = false))
    }

    @Test
    fun `自动连关掉时_缺附近的设备权限也不影响`() {
        val h = hint(
            autoConnect = false, nearbyGranted = false,
            currentSsid = null, connected = false
        )!!
        assertEquals(AutoFlowHint.Action.CONNECT_WIFI, h.action)
        assertTrue(h.text.contains("选班自动连 WiFi"))
    }

    @Test
    fun `连的是别的班_给连接本班WiFi`() {
        val h = hint(currentSsid = "HYZ-2503")!!
        assertTrue(h.blocked)
        assertEquals(AutoFlowHint.Action.CONNECT_WIFI, h.action)
        assertTrue(h.text.contains("不是本班"))
        assertTrue(h.text.contains("HYZ-2503"))
    }

    @Test
    fun `还没连WiFi_说明连上后会自动测速`() {
        val h = hint(connected = false, currentSsid = null)!!
        assertEquals(AutoFlowHint.Action.CONNECT_WIFI, h.action)
        assertTrue(h.text.contains("还没连上"))
        assertFalse(h.blocked)
    }

    @Test
    fun `系统低于Android10_不提供连本班按钮`() {
        val h = hint(connected = false, currentSsid = null, supported = false)!!
        assertTrue(h.blocked)
        assertEquals(AutoFlowHint.Action.NONE, h.action)
        assertTrue(h.text.contains("Android 10"))
    }

    @Test
    fun `自动测速关掉但连对了_提示手动点测试`() {
        val h = hint(autoInspect = false)!!
        assertFalse(h.blocked)
        assertTrue(h.text.contains("自动测速并归档"))
    }

    @Test
    fun `本周已测过并归档_说明自动流程会跳过`() {
        val h = hint(hasNet = true, hasShot = true)!!
        assertTrue(h.text.contains("已测过并归档"))
    }

    @Test
    fun `只测过没归档_自动流程还会接手归档_不提示`() {
        assertNull(hint(hasNet = true))
    }

    @Test
    fun `SSID大小写不同算连对`() {
        assertNull(hint(expectedSsid = "HYZ-2501", currentSsid = "hyz-2501"))
    }

    @Test
    fun `没设SSID且两个开关都关_先说都关了`() {
        val h = hint(autoConnect = false, autoInspect = false, expectedSsid = null)!!
        assertTrue(h.text.contains("都关闭"))
        assertEquals(AutoFlowHint.Action.NONE, h.action)
    }

    @Test
    fun `提示文字都不为空`() {
        val samples = listOf(
            hint(autoConnect = false, autoInspect = false)!!,
            hint(expectedSsid = null)!!,
            hint(currentSsid = "OTHER")!!
        )
        samples.forEach { assertTrue(it.text.isNotBlank()) }
    }
}
