package com.fieldops.wifiinspect.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.fieldops.wifiinspect.data.RoomRecord

/**
 * 班级格子副标题的规则 —— **主页列表、详情页的切换弹层、状态图三处共用这一份**。
 *
 * 为什么抽出来：两处原来各写一遍，结果弹层里只写了「已完成 / 待归档 / 待巡检」，
 * 主页写的是绑定的 WiFi 名 —— 同一个班在两个地方显示不同的东西，现场第一反应是
 * 其中一处坏了。规则抽成函数之后，改口径只改一处，不可能再漂。
 *
 * 至于"要不要显示 SSID"这个产品判断本身，理由在主页格子（[ClassTile]）那边：
 * 站在教室门口就能核对"我连的是不是这个班"，不用点进去才知道。
 * 弹层里同理 —— 而且那里一次能看到 48 个班的绑定值，绑错的一眼就露出来。
 */
internal object TileLabeling {

    /** 这个班算不算"已完成"（有归档截图）。`done` 的定义在 [RoomRecord.done]。 */
    fun isDone(record: RoomRecord?): Boolean = record?.done == true

    /** 测过速但没归档 —— 最容易漏的一步，界面上单独给一个中间态（浅黄）。 */
    fun isTestedOnly(record: RoomRecord?): Boolean = !isDone(record) && record?.net != null

    /**
     * 状态文字。**只在没记过 SSID 时才会被看到**（见 [subtitleOf]）。
     *
     * 已完成时带上截图张数：「已完成 · 2张」比「已完成」多一个"它真的存下来了"的证据。
     */
    fun statusTextOf(record: RoomRecord?): String = when {
        isDone(record) -> {
            val status = record?.statusEnum?.label ?: "已完成"
            val shots = record?.shotCount ?: 0
            if (shots > 0) "$status · ${shots}张" else status
        }
        isTestedOnly(record) -> "已测 · 待归档"
        else -> "待巡检"
    }

    /**
     * 副标题：记过 SSID 就显示 SSID，没记过（还没测过）退回状态文字。
     *
     * 空串按"没记过"处理：老数据或手工改过的清单里可能出现 `""`，
     * 直接 `?:` 会得到一个空白副标题，看起来像格子坏了。
     */
    fun subtitleOf(expectedSsid: String?, statusText: String): String =
        expectedSsid?.takeIf { it.isNotBlank() } ?: statusText

    /**
     * 这个班绑的 SSID 是不是就是当前连着的那个。
     *
     * 忽略大小写：SSID 本身大小写敏感，但现场录入/系统回显的差异比"真有两个
     * 只差大小写的热点"常见得多，这里宁可宽松 —— 标错了只是颜色，标漏了会让人
     * 以为绑定失效。
     */
    fun isSsidMatched(expectedSsid: String?, currentSsid: String?): Boolean =
        !expectedSsid.isNullOrBlank() && expectedSsid.equals(currentSsid, ignoreCase = true)

    /**
     * 副标题颜色：和当前连着的 WiFi 一致就用主色标出来，否则退回内容色。
     *
     * 不做"不一致就标红" —— 连着别的班时 47 个格子会全红，反而看不出重点。
     */
    fun subtitleColor(matched: Boolean, content: Color, primary: Color): Color =
        if (matched) primary else content.copy(alpha = 0.85f)
}

/** 格子三态配色。抽出来是为了让**状态图和屏幕**用同一份，改配色不会只改一处。 */
internal data class TileColors(
    val container: Color,
    val content: Color,
    val border: Color
)

@Composable
internal fun tileColors(done: Boolean, testedOnly: Boolean): TileColors {
    val scheme = MaterialTheme.colorScheme
    return TileColors(
        container = when {
            done -> scheme.primaryContainer
            testedOnly -> scheme.tertiaryContainer
            else -> scheme.surface
        },
        content = when {
            done -> scheme.onPrimaryContainer
            testedOnly -> scheme.onTertiaryContainer
            else -> scheme.onSurface
        },
        border = when {
            done -> scheme.primary
            testedOnly -> scheme.tertiary.copy(alpha = 0.45f)
            else -> scheme.outline.copy(alpha = 0.35f)
        }
    )
}
