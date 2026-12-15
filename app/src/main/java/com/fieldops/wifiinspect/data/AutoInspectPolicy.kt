package com.fieldops.wifiinspect.data

/**
 * 「进班自动测速并归档」的判定。纯函数，不碰磁盘、不碰 WiFi 回调 —— 和 1.13.0 的
 * [AutoWifiPolicy] 一样，把"这一下该不该动手"从 ViewModel 里拆出来单测。
 *
 * 逐班看四个事实：开没开自动测、是不是本周视图、这会儿忙不忙、连的是不是本班，
 * 再加上这个班本周已有的记录，决定下一步：
 *
 * - [Decision.TEST_AND_ARCHIVE]：还没测过也没截图 → 测完自动截图归档
 * - [Decision.TEST_ONLY]：已有归档截图（可能是手动导的第三方图）→ 只补测速，
 *   **不覆盖**那张图。自动归档如果覆盖了用户亲手传的图，是没法撤销的
 * - [Decision.ARCHIVE_ONLY]：测过速但还没截图 → 不必重测，直接把现有结果截下来
 * - [Decision.ALREADY_DONE]：测过也归档了 → 什么都不做，别每次进班都重测
 *
 * 为什么必须先确认「连的是本班 WiFi」：在别的班的网上测出来的是假数据，比没测更糟。
 * 读不到当前 SSID 也按"没连对"处理 —— 证据不足就不测，等连上了（或用户手动测）再说。
 */
object AutoInspectPolicy {

    enum class Decision {
        TEST_AND_ARCHIVE,
        TEST_ONLY,
        ARCHIVE_ONLY,
        ALREADY_DONE,
        DISABLED,
        READ_ONLY,
        BUSY,
        NOT_BOUND,
        NOT_CONNECTED
    }

    fun decide(
        enabled: Boolean,
        currentWeek: Boolean,
        busy: Boolean,
        running: Boolean,
        expectedSsid: String?,
        connectedSsid: String?,
        hasNet: Boolean,
        hasShot: Boolean
    ): Decision {
        if (!enabled) return Decision.DISABLED
        if (!currentWeek) return Decision.READ_ONLY
        if (busy || running) return Decision.BUSY

        val expected = expectedSsid?.trim().orEmpty()
        if (expected.isEmpty()) return Decision.NOT_BOUND
        val connected = connectedSsid?.trim().orEmpty()
        if (connected.isEmpty() || !expected.equals(connected, ignoreCase = true)) {
            return Decision.NOT_CONNECTED
        }

        return when {
            hasNet && hasShot -> Decision.ALREADY_DONE
            hasNet -> Decision.ARCHIVE_ONLY
            hasShot -> Decision.TEST_ONLY
            else -> Decision.TEST_AND_ARCHIVE
        }
    }
}
