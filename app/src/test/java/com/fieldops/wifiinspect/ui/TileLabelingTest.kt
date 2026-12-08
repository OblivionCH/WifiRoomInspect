package com.fieldops.wifiinspect.ui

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
 */
class TileLabelingTest {

    @Test
    fun `记过 SSID 就显示 SSID`() {
        assertEquals("AP-G1-01", TileLabeling.subtitleOf("AP-G1-01", "已完成"))
    }

    @Test
    fun `没记过就退回状态文字`() {
        assertEquals("待巡检", TileLabeling.subtitleOf(null, "待巡检"))
        assertEquals("已完成", TileLabeling.subtitleOf(null, "已完成"))
    }

    @Test
    fun `空串按没记过处理`() {
        // 老数据/手改清单里可能出现空串，直接显示会得到一个空白副标题
        assertEquals("待归档", TileLabeling.subtitleOf("", "待归档"))
        assertEquals("待归档", TileLabeling.subtitleOf("   ", "待归档"))
    }

    @Test
    fun `和当前连着的 WiFi 一致才算匹配`() {
        assertTrue(TileLabeling.isSsidMatched("AP-G1-01", "AP-G1-01"))
    }

    @Test
    fun `大小写差异算同一张网`() {
        // 系统回显的大小写不一定和录入时一致；标漏了会让人以为绑定失效
        assertTrue(TileLabeling.isSsidMatched("AP-G1-01", "ap-g1-01"))
    }

    @Test
    fun `名字不同就是不匹配`() {
        assertFalse(TileLabeling.isSsidMatched("AP-G1-01", "AP-G1-02"))
    }

    @Test
    fun `没记过或没连上都不算匹配`() {
        assertFalse(TileLabeling.isSsidMatched(null, "AP-G1-01"))
        assertFalse(TileLabeling.isSsidMatched("AP-G1-01", null))
        assertFalse(TileLabeling.isSsidMatched("", ""))
    }
}
