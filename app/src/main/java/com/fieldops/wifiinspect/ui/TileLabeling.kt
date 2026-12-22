package com.fieldops.wifiinspect.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.fieldops.wifiinspect.data.RoomRecord
import com.fieldops.wifiinspect.data.RoomVerdict
import com.fieldops.wifiinspect.data.RoomVerdicts

/**
 * 班级格子的口径 —— **主页列表、详情页的切换弹层、状态图三处共用这一份**。
 *
 * 为什么抽出来：两处原来各写一遍，结果弹层里只写了「已完成 / 待归档 / 待巡检」，
 * 主页写的是绑定的 WiFi 名 —— 同一个班在两个地方显示不同的东西，现场第一反应是
 * 其中一处坏了。规则抽成函数之后，改口径只改一处，不可能再漂。
 *
 * 1.10.0 起判定本身挪到了 [RoomVerdicts]（纯 data 层、有单测），
 * 这里只负责"结论怎么变成一个格子"。结论一共八档，颜色只分五档视觉
 * —— 值越多越要靠文字，颜色只用来分"要不要现在去现场"。
 */
internal object TileLabeling {

    /** 这个班算不算"已完成"（有归档截图）。`done` 的定义在 [RoomRecord.done]。 */
    fun isDone(record: RoomRecord?): Boolean = record?.done == true

    /**
     * 班级卡片上的「楼栋 / 楼层」小字（1.34.0）。
     *
     * 值就是楼层分组的原值（`groupOf` 已 normalize）：「1号楼 2层」或手写路线。
     * 没设置 / 空白返回 null —— 卡片上那一行整个不渲染，布局回到原来的两行。
     */
    fun groupBadgeOf(group: String?): String? =
        group?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * 结论。规则在 [RoomVerdicts.of]，这里只是补上界面需要的空值保护。
     *
     * 1.20.0 起不传"现在连着谁"：串网只认测速当时落盘的实测 SSID ——
     * 手机连着别班的网准备去测下一个班时，已测好的班不该整片变橙。
     * "当前连的正好是这格绑的网"那条蓝色提示仍在 [highlight] 里，用的是实时 SSID。
     */
    fun verdict(record: RoomRecord?, expectedSsid: String?): RoomVerdict =
        RoomVerdicts.of(record, expectedSsid)

    /**
     * 状态文字。**只在副标题没被"异常"占掉时才会被看到**（见 [subtitleOf]）。
     *
     * 已完成时带上截图张数：「已完成 · 2张」比「已完成」多一个"它真的存下来了"的证据。
     */
    fun statusTextOf(record: RoomRecord?, verdict: RoomVerdict): String {
        val shots = record?.shotCount ?: 0
        return when (verdict) {
            RoomVerdict.NOT_TESTED -> "待巡检"
            RoomVerdict.OK -> if (shots > 0) "已完成 · ${shots}张" else "已完成"
            RoomVerdict.ARCHIVED_ONLY -> if (shots > 0) "已归档 · ${shots}张" else "已归档"
            else -> verdict.label
        }
    }

    /**
     * 副标题：**异常优先，正常才显示 SSID**。
     *
     * 格子第二行只有一行、十号字，塞不下「串网 · HYZ-2503」。所以定这个优先级：
     * 有异常时把异常写在脸上（那时候用户最需要知道的不是 SSID 是多少，
     * 而是"这个班不对劲"），一切正常才回到"我连的是不是这个班"这个问题上。
     */
    fun subtitleOf(expectedSsid: String?, verdict: RoomVerdict, statusText: String): String {
        val attention = when (verdict) {
            RoomVerdict.NO_SIGNAL,
            RoomVerdict.OFFLINE,
            RoomVerdict.SSID_MISMATCH,
            RoomVerdict.SLOW -> verdict.label
            else -> null
        }
        if (attention != null) return attention
        return expectedSsid?.takeIf { it.isNotBlank() } ?: statusText
    }

    /** 这个班绑的 SSID 是不是就是当前连着的那个。规则和判定共用一份。 */
    fun isSsidMatched(expectedSsid: String?, currentSsid: String?): Boolean =
        RoomVerdicts.ssidMatches(expectedSsid, currentSsid)

    /**
     * 副标题颜色：和当前连着的 WiFi 一致就用主色标出来，否则退回内容色。
     *
     * 不做"不一致就标红" —— 连着别的班时 47 个格子会全红，反而看不出重点。
     * 真正需要强调的"串网"已经由底色和副标题文字表达过了。
     */
    fun subtitleColor(matched: Boolean, content: Color, primary: Color): Color =
        if (matched) primary else content.copy(alpha = 0.85f)

    /**
     * 副标题要不要标成主色 = **明确匹配**。
     *
     * 和 [RoomVerdicts.isMismatch] 不是一个问题：那边问"能不能指控它连错网"，
     * 证据不足时不敢下结论；这边问"能不能显示成核对通过"，没有 SSID 就不该标。
     */
    fun highlight(verdict: RoomVerdict, expectedSsid: String?, currentSsid: String?): Boolean =
        verdict == RoomVerdict.OK && RoomVerdicts.ssidMatches(expectedSsid, currentSsid)
}

/** 格子配色。抽出来是为了让**状态图和屏幕**用同一份，改配色不会只改一处。 */
internal data class TileColors(
    val container: Color,
    val content: Color,
    val border: Color
)

/**
 * 八档结论 → 五档配色。
 *
 * | 结论 | 底色 | 现场含义 |
 * |---|---|---|
 * | 正常 | 主色 | 这个班这周没事 |
 * | 网络差 | 次色 | 通，但慢/延时高，找时间复测 |
 * | 连不上 / 串网 | 错误色 | 现在就得去现场 |
 * | 无信号 | 灰底红边 | 连都连不上，先看设备 |
 * | 半成品（只归档 / 只测速） | 第三色 | 还差一步 |
 * | 未测 | 白底 | 还没开始 |
 */
@Composable
internal fun tileColors(verdict: RoomVerdict): TileColors {
    val scheme = MaterialTheme.colorScheme
    return when (verdict) {
        RoomVerdict.OK -> TileColors(
            container = scheme.primaryContainer,
            content = scheme.onPrimaryContainer,
            border = scheme.primary
        )

        RoomVerdict.SLOW -> TileColors(
            container = scheme.secondaryContainer,
            content = scheme.onSecondaryContainer,
            border = scheme.secondary
        )

        RoomVerdict.OFFLINE,
        RoomVerdict.SSID_MISMATCH -> TileColors(
            container = scheme.errorContainer,
            content = scheme.onErrorContainer,
            border = scheme.error
        )

        // 灰底红边：不是"测出来坏了"，是"根本没测成"，得先去看设备
        RoomVerdict.NO_SIGNAL -> TileColors(
            container = scheme.surfaceVariant,
            content = scheme.onSurfaceVariant,
            border = scheme.error
        )

        RoomVerdict.ARCHIVED_ONLY,
        RoomVerdict.TESTED_ONLY -> TileColors(
            container = scheme.tertiaryContainer,
            content = scheme.onTertiaryContainer,
            border = scheme.tertiary.copy(alpha = 0.45f)
        )

        RoomVerdict.NOT_TESTED -> TileColors(
            container = scheme.surface,
            content = scheme.onSurface,
            border = scheme.outline.copy(alpha = 0.35f)
        )
    }
}
