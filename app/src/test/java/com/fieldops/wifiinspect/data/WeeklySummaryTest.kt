package com.fieldops.wifiinspect.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「本周巡检小结」文本（1.14.0）。
 *
 * 这段文字是要直接复制到群里的，数字和班名错一个就是一次误报，所以钉的是**整段文本**。
 */
class WeeklySummaryTest {

    private fun room(grade: String, label: String, id: String) = RoomInfo(grade, label, id)

    private fun net(
        latency: Long = 20L,
        down: Double = 50.0,
        online: Boolean = true,
        normal: Boolean = true,
        ssid: String? = null,
        rssi: Int? = null
    ) = NetSnapshot(
        latencyMs = latency,
        downMbps = down,
        online = online,
        normal = normal,
        testedAt = 1_767_000_000_000L,
        ssid = ssid,
        rssi = rssi
    )

    private fun shot() = ShotRecord("x.png", 1L, 10L)

    @Test
    fun `混合情况_每个班只进一个桶_异常写清原因_待完成写清档位`() {
        val rooms = listOf(
            room("高一", "2601", "A"),
            room("高一", "2602", "B"),
            room("高二", "2501", "C"),
            room("高二", "2502", "D"),
            room("高二", "2503", "E"),
            room("高三", "2401", "F"),
            room("高三", "2402", "G"),
            room("高三", "2403", "H")
        )
        val manifest = WeekManifest(
            week = "2026-12-14",
            rooms = mapOf(
                // 正常：测过 + 有图
                "A" to RoomRecord(id = "A", net = net(), shots = listOf(shot())),
                // 网络差：延时超 400、下行还够 → 只报延时
                "B" to RoomRecord(id = "B", net = net(latency = 520, down = 30.0, normal = false), shots = listOf(shot())),
                // 串网：应为 2501，实测 2503（用记录里落盘的 ssid 判）
                "C" to RoomRecord(id = "C", net = net(ssid = "HYZ-2503"), shots = listOf(shot())),
                // 连不上：公网不通
                "D" to RoomRecord(id = "D", net = net(online = false, normal = false), shots = listOf(shot())),
                // 无信号：人工标记
                "E" to RoomRecord(id = "E", mark = RoomMarks.NO_SIGNAL),
                // 未测
                "F" to RoomRecord(id = "F"),
                // 已测未归档
                "G" to RoomRecord(id = "G", net = net()),
                // 已归档未测
                "H" to RoomRecord(id = "H", shots = listOf(shot()))
            )
        )
        val text = WeeklySummary.build(
            schoolName = "弘益高级中学",
            termWeekNo = 15,
            weekStart = "12-14",
            weekEnd = "12-20",
            classes = rooms,
            manifest = manifest,
            ssidMap = mapOf(
                "A" to "HYZ-2601",
                "B" to "HYZ-2602",
                "C" to "HYZ-2501",
                "D" to "HYZ-2502",
                "E" to "HYZ-2503"
            )
        )
        val expected = """
            【弘益高级中学 · 第15周】巡检小结 12-14 ~ 12-20
            已完成 5/8 ｜ 正常 1 ｜ 异常 4 ｜ 待完成 3
            异常 4 个：
            · 高一 2602 — 网络差（延时 520ms）
            · 高二 2501 — 串网（应为 HYZ-2501，实测 HYZ-2503）
            · 高二 2502 — 连不上（连上了 WiFi 但公网不通）
            · 高二 2503 — 无信号（已标记连不上 WiFi）
            待完成 3 个：
            · 高三 2401 — 未测
            · 高三 2402 — 已测未归档
            · 高三 2403 — 已归档未测
        """.trimIndent()
        assertEquals(expected, text)
    }

    @Test
    fun `全部正常且完成_写没有异常和全部完成`() {
        val rooms = listOf(room("高一", "2601", "A"))
        val manifest = WeekManifest(
            week = "2026-12-14",
            rooms = mapOf("A" to RoomRecord(id = "A", net = net(), shots = listOf(shot())))
        )
        val text = WeeklySummary.build(
            schoolName = "弘益高级中学",
            termWeekNo = null,
            weekStart = "12-14",
            weekEnd = "12-20",
            classes = rooms,
            manifest = manifest,
            ssidMap = mapOf("A" to "HYZ-2601")
        )
        assertEquals(
            "【弘益高级中学】巡检小结 12-14 ~ 12-20\n" +
                "已完成 1/1 ｜ 正常 1 ｜ 异常 0 ｜ 待完成 0\n" +
                "本周没有异常班级。\n" +
                "全部完成。",
            text
        )
    }

    @Test
    fun `网络差只报越线的那个指标_下行不够时不写延时`() {
        val rooms = listOf(room("高一", "2601", "A"))
        val manifest = WeekManifest(
            week = "2026-12-14",
            rooms = mapOf(
                "A" to RoomRecord(
                    id = "A",
                    net = net(latency = 30, down = 0.24, normal = false),
                    shots = listOf(shot())
                )
            )
        )
        val text = WeeklySummary.build("X", null, "12-14", "12-20", rooms, manifest, mapOf("A" to "HYZ-2601"))
        assertTrue(text, text.contains("· 高一 2601 — 网络差（下行 0.2Mbps）"))
        assertFalse(text, text.contains("延时"))
    }

    @Test
    fun `老记录没落盘实测网络_判不出串网_不能凭空指控`() {
        val rooms = listOf(room("高一", "2601", "A"))
        val manifest = WeekManifest(
            week = "2026-12-14",
            rooms = mapOf("A" to RoomRecord(id = "A", net = net(ssid = null), shots = listOf(shot())))
        )
        val text = WeeklySummary.build("X", null, "12-14", "12-20", rooms, manifest, mapOf("A" to "HYZ-2601"))
        assertTrue(text, text.contains("正常 1 ｜ 异常 0"))
        assertTrue(text, text.contains("本周没有异常班级。"))
        assertFalse(text, text.contains("串网"))
    }

    @Test
    fun `校名为空时用班级巡检兜底_缺周次就不带周次`() {
        val text = WeeklySummary.build("   ", null, "12-14", "12-20", emptyList(), WeekManifest.empty("2026-12-14"))
        assertTrue(text, text.startsWith("【班级巡检】巡检小结 12-14 ~ 12-20"))
        assertTrue(text, text.contains("已完成 0/0"))
        assertTrue(text, text.contains("待完成 0"))
    }
}
