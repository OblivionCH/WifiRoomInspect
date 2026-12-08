package com.fieldops.wifiinspect.ui

/**
 * 班级格子副标题的规则 —— **主页列表和详情页的切换弹层共用这一份**。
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
}
