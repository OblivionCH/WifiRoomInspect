package com.fieldops.wifiinspect.data

/**
 * 「选班自动连本班 WiFi」的判定。**纯函数**，不碰系统、不碰磁盘 ——
 * 系统状态由调用方（`InspectionViewModel.onRoomOpened`）读好后传进来。
 *
 * 为什么单独抽出来：这条规则里全是「不连」的例外（开关关了、系统不支持、
 * 历史周只读、还没绑 SSID、正在连别的、已经连着它了），每一种少判一条的后果
 * 都是现场多弹一次系统框，或者该连的时候不连。写成纯函数才好在 JVM 上全钉住。
 *
 * 1.19.0 加了 [Decision.RELEASE]：进一个**没绑 SSID** 的班时，如果 App 自己
 * 还挂着之前那条 `WifiNetworkSpecifier` 连接/请求（[appLinkedSsid] 非空或
 * [connecting] 为真），必须把它断掉 —— 只要 App 还攥着这条请求，用户在系统
 * WiFi 列表里点其他网络就可能点了没反应。这事与「选班自动连」开关无关。
 */
object AutoWifiPolicy {

    enum class Decision {
        /** 该连：进班就直接发起连接。 */
        CONNECT,
        /** 当前已经连着本班的目标 WiFi，不用再打扰。 */
        ALREADY_ON,
        /** 这个班还没绑过 SSID —— 自动连不知道连哪个，也没有 App 的连接要放。 */
        NO_TARGET,
        /** 这个班没绑 SSID，但 App 自己还挂着连接 / 请求：先断开，交给用户手动连。 */
        RELEASE,
        /** 设置里关掉了。 */
        DISABLED,
        /** Android 10 以下没有 WifiNetworkSpecifier。 */
        UNSUPPORTED,
        /** 历史周只读，准备看资料，不是去巡检。 */
        READ_ONLY,
        /** 已经有连接在走（系统确认框还挂着）。 */
        BUSY
    }

    /**
     * [currentSsid] 传**当前实际连着的** SSID（读不到时传 null）：
     * 能读到且和 [expectedSsid] 相同（忽略大小写与首尾空白）就算已在目标网上；
     * 读不到时按「不确定」处理，照常发起连接 —— 连接本身也会让系统回显名字。
     *
     * [appLinkedSsid] 传本 App 自己建的那条连接（`WifiConnector.connectedSsid()`），
     * 不是系统当前网络；只用来判断「没绑 SSID 的班要不要先断开 App 的连接」。
     */
    fun decide(
        enabled: Boolean,
        supported: Boolean,
        currentWeek: Boolean,
        connecting: Boolean,
        expectedSsid: String?,
        currentSsid: String?,
        appLinkedSsid: String? = null
    ): Decision {
        val expected = expectedSsid?.trim().orEmpty()
        // 没绑 SSID 的班：不管自动连开关 / 系统版本 / 周次，先把 App 自己的连接放掉。
        // 放在最前面，是因为「断开」不是「自动连」，不能被开关关掉或 BUSY 挡掉
        if (expected.isEmpty()) {
            return if (connecting || !appLinkedSsid.isNullOrBlank()) {
                Decision.RELEASE
            } else {
                Decision.NO_TARGET
            }
        }
        if (!enabled) return Decision.DISABLED
        if (!supported) return Decision.UNSUPPORTED
        if (connecting) return Decision.BUSY
        if (!currentWeek) return Decision.READ_ONLY
        val current = currentSsid?.trim().orEmpty()
        if (current.isNotEmpty() && current.equals(expected, ignoreCase = true)) {
            return Decision.ALREADY_ON
        }
        return Decision.CONNECT
    }
}
