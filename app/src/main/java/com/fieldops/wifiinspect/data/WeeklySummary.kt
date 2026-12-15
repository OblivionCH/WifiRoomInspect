package com.fieldops.wifiinspect.data

import java.util.Locale

/**
 * 「本周巡检小结」的可复制文本（1.14.0）。
 *
 * 状态图是给群里一眼看"齐没齐"的；这份文字小结是给工作群留一句能追溯的话：
 * 完成了多少、哪几个班有问题、问题是什么、哪几个班还没做完。
 *
 * 纯函数，方便单测 —— 文案里每个数字、每个班名都要能被钉住。
 * 结论一律走 [RoomVerdicts.of]，和界面、状态图、飞书同一份规则，不在这里另判。
 */
object WeeklySummary {

    /** 待完成的分档：这三档都还没凑齐"测速 + 归档截图"两份证据。 */
    private val PENDING = setOf(
        RoomVerdict.NOT_TESTED,
        RoomVerdict.ARCHIVED_ONLY,
        RoomVerdict.TESTED_ONLY
    )

    /**
     * @param weekStart / [weekEnd] 已经是 `12-14` 这种短日期，和列表页头部的口径一致
     * @param ssidMap 班级 id → 该班登记的 SSID（[RoomMetaStore]）
     *
     * 串网判断用记录里落盘的 `net.ssid`（测速那一刻真正连的网），而不是某一张
     * 全局的"当前 WiFi" —— 汇总的是**这一周每个班各自的测量**，拿现在的连接状态
     * 去判上周或别的班，只会得出错误结论。
     */
    fun build(
        schoolName: String,
        termWeekNo: Int?,
        weekStart: String,
        weekEnd: String,
        classes: List<RoomInfo>,
        manifest: WeekManifest,
        ssidMap: Map<String, String> = emptyMap()
    ): String {
        val school = schoolName.trim().ifEmpty { "班级巡检" }
        val weekLabel = termWeekNo?.takeIf { it >= 1 }?.let { " · 第${it}周" } ?: ""
        val range = when {
            weekStart.isNotBlank() && weekEnd.isNotBlank() -> " $weekStart ~ $weekEnd"
            weekStart.isNotBlank() -> " $weekStart"
            else -> ""
        }

        val abnormal = ArrayList<Pair<RoomInfo, String>>()
        val pending = ArrayList<Pair<RoomInfo, String>>()
        var ok = 0
        classes.forEach { room ->
            val record = manifest.rooms[room.id]
            val expected = ssidMap[room.id]
            val verdict = RoomVerdicts.of(record, expected, record?.net?.ssid)
            when {
                verdict.severity == RoomVerdict.Severity.CRITICAL ||
                    verdict.severity == RoomVerdict.Severity.WARNING -> {
                    abnormal += room to abnormalText(verdict, record, expected)
                }
                verdict == RoomVerdict.OK -> ok++
                verdict in PENDING -> pending += room to verdict.label
                // 枚举未来加新档时兜底归到待完成，不要悄悄漏掉一个班
                else -> pending += room to verdict.label
            }
        }
        val done = classes.count { manifest.rooms[it.id]?.done == true }

        return buildString {
            appendLine("【$school$weekLabel】巡检小结$range")
            append("已完成 $done/${classes.size} ｜ 正常 $ok ｜ 异常 ${abnormal.size} ｜ 待完成 ${pending.size}")
            if (abnormal.isEmpty()) {
                appendLine()
                append("本周没有异常班级。")
            } else {
                appendLine()
                appendLine("异常 ${abnormal.size} 个：")
                abnormal.forEachIndexed { index, (room, detail) ->
                    append("· ${room.fullName} — $detail")
                    if (index != abnormal.lastIndex) appendLine()
                }
            }
            if (pending.isEmpty()) {
                appendLine()
                append("全部完成。")
            } else {
                appendLine()
                appendLine("待完成 ${pending.size} 个：")
                pending.forEachIndexed { index, (room, label) ->
                    append("· ${room.fullName} — $label")
                    if (index != pending.lastIndex) appendLine()
                }
            }
        }
    }

    /** 异常那一行破折号后面的说明：问题越具体，收到的人越知道该看什么。 */
    private fun abnormalText(
        verdict: RoomVerdict,
        record: RoomRecord?,
        expectedSsid: String?
    ): String {
        val net = record?.net
        return when (verdict) {
            RoomVerdict.NO_SIGNAL -> "无信号（已标记连不上 WiFi）"
            RoomVerdict.OFFLINE -> "连不上（连上了 WiFi 但公网不通）"
            RoomVerdict.SSID_MISMATCH -> {
                val expected = expectedSsid?.trim().orEmpty().ifEmpty { "—" }
                val actual = net?.ssid?.trim().orEmpty().ifEmpty { "未知网络" }
                "串网（应为 $expected，实测 $actual）"
            }
            RoomVerdict.SLOW -> {
                val parts = ArrayList<String>(2)
                net?.latencyMs?.takeIf { it > NetProbeResult.LATENCY_LIMIT_MS }
                    ?.let { parts += "延时 ${it}ms" }
                net?.downMbps?.takeIf { it < NetProbeResult.DOWNLOAD_LIMIT_MBPS }
                    ?.let { parts += "下行 ${String.format(Locale.US, "%.1f", it)}Mbps" }
                val detail = if (parts.isEmpty()) "不达标" else parts.joinToString(" / ")
                "网络差（$detail）"
            }
            else -> verdict.label
        }
    }
}
