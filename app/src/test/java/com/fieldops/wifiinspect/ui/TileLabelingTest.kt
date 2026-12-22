package com.fieldops.wifiinspect.ui

import com.fieldops.wifiinspect.data.RoomVerdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 班级格子副标题。
 *
 * 守的是一条**一致性**：主页列表和切换弹层必须显示同一个答案。
 * 这条规则原来在两处各写了一遍，弹层那处漏了 SSID —— 用户看到的是
 * "同一个班在两处长得不一样"，第一反应是其中一处坏了。
 *
 * 1.10.0 起了八档结论，副标题的优先级也跟着定死：**异常优先，正常才让位给 SSID**。
 */
class TileLabelingTest {

    @Test
    fun `正常时显示 SSID`() {
        assertEquals("AP-G1-01", subtitle("AP-G1-01", RoomVerdict.OK, "已完成"))
    }

    @Test
    fun `没记过 SSID 就退回状态文字`() {
        assertEquals("待巡检", subtitle(null, RoomVerdict.NOT_TESTED, "待巡检"))
        assertEquals("已完成", subtitle(null, RoomVerdict.OK, "已完成"))
    }

    @Test
    fun `空串按没记过处理`() {
        // 老数据/手改清单里可能出现空串，直接显示会得到一个空白副标题
        assertEquals("可归档", subtitle("", RoomVerdict.ARCHIVED_ONLY, "可归档"))
        assertEquals("可归档", subtitle("   ", RoomVerdict.ARCHIVED_ONLY, "可归档"))
    }

    @Test
    fun `有异常时异常压过 SSID`() {
        // 格子只有一行十号字。这时候用户最需要知道的是"这个班不对劲"，
        // 而不是"我连的是哪个网"
        assertEquals("串网", subtitle("AP-G1-01", RoomVerdict.SSID_MISMATCH, "已完成"))
        assertEquals("连不上", subtitle("AP-G1-01", RoomVerdict.OFFLINE, "连不上"))
        assertEquals("无信号", subtitle("AP-G1-01", RoomVerdict.NO_SIGNAL, "无信号"))
        assertEquals("网络差", subtitle("AP-G1-01", RoomVerdict.SLOW, "网络差"))
    }

    @Test
    fun `半成品状态仍然让位给 SSID`() {
        // 「已测未归档」不是网络异常，站门口核对 WiFi 的需求还在
        assertEquals("AP-G1-01", subtitle("AP-G1-01", RoomVerdict.TESTED_ONLY, "已测未归档"))
        assertEquals("AP-G1-01", subtitle("AP-G1-01", RoomVerdict.ARCHIVED_ONLY, "已归档"))
    }

    // ---------------------------------------------------------------- 高亮

    @Test
    fun `两边都有值且相同才算高亮`() {
        assertTrue(TileLabeling.highlight(RoomVerdict.OK, "AP-G1-01", "AP-G1-01"))
        // 大小写差异算同一张网：系统回显的大小写不一定和录入时一致
        assertTrue(TileLabeling.highlight(RoomVerdict.OK, "AP-G1-01", "ap-g1-01"))
    }

    @Test
    fun `名字不同不高亮`() {
        assertFalse(TileLabeling.highlight(RoomVerdict.OK, "AP-G1-01", "AP-G1-02"))
    }

    @Test
    fun `没记过或没连上都不高亮`() {
        // 没有 SSID 的格子不该被标成"核对通过"的样子
        assertFalse(TileLabeling.highlight(RoomVerdict.NOT_TESTED, null, "AP-G1-01"))
        assertFalse(TileLabeling.highlight(RoomVerdict.OK, "AP-G1-01", null))
        assertFalse(TileLabeling.highlight(RoomVerdict.OK, "", ""))
    }

    @Test
    fun `结论不是正常时不高亮`() {
        // 副标题写着「串网」却用主色高亮，等于自己打自己
        assertFalse(TileLabeling.highlight(RoomVerdict.SSID_MISMATCH, "AP-G1-01", "AP-G1-01"))
        assertFalse(TileLabeling.highlight(RoomVerdict.SLOW, "AP-G1-01", "AP-G1-01"))
    }

    // ---------------------------------------------------------------- 位置小字（1.34.0）

    @Test
    fun `班级卡片位置小字_设置过就原样显示`() {
        // 值就是楼层分组的原值：预设拼的「楼栋 楼层」和手写路线都一样显示
        assertEquals("1号楼 2层", TileLabeling.groupBadgeOf("1号楼 2层"))
        assertEquals("实验楼路线", TileLabeling.groupBadgeOf("实验楼路线"))
    }

    @Test
    fun `班级卡片位置小字_没设置或空白返回null`() {
        // 没设分组的班不渲染这一行 —— null 让 UI 的 if 分支整个跳过，
        // 不能返回空串，否则会留一个占高度的空 Text
        assertEquals(null, TileLabeling.groupBadgeOf(null))
        assertEquals(null, TileLabeling.groupBadgeOf(""))
        assertEquals(null, TileLabeling.groupBadgeOf("   "))
    }

    private fun subtitle(ssid: String?, verdict: RoomVerdict, statusText: String): String =
        TileLabeling.subtitleOf(expectedSsid = ssid, verdict = verdict, statusText = statusText)
}
