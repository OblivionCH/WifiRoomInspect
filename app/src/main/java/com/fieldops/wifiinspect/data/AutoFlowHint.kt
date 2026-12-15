package com.fieldops.wifiinspect.data

/**
 * 「自动连 WiFi / 自动测速并归档」为什么没跑 —— 把被什么挡住翻译成一句人话 +
 * 一个可点的下一步（1.15.0）。纯函数：系统状态（权限、连接、SSID）由界面读好后传进来。
 *
 * 为什么需要它：1.13.0 / 1.14.0 的自动流程是静默的 —— 开关开着、进了班却什么都没发生，
 * 现场只看得到「还没连」「没测」，看不出是没给「附近的设备」权限、定位总开关关了、
 * 还是本班压根没登记 SSID。这里把原因按**现场排查顺序**逐条判出来：
 *
 * 1. 两个自动开关都关了 → 说明"是关了，不是坏了"
 * 2. 没登记本班 SSID → 自动连/自动测都无从谈起（给「手动设置」入口）
 * 3. 系统低于 Android 10 → 不能在 App 内连 WiFi
 * 4. 缺「附近的设备」权限 → 自动连会被系统挡掉（给「去授权」）
 * 5. 连着 WiFi 却读不到名字 → 定位权限 / 定位开关 / ROM 屏蔽，无法确认是不是本班
 * 6. 没连 / 连错班 → 给「连接本班 WiFi」
 * 7. 连对了但自动测速关了 / 已测完归档 → 说明会跳过
 *
 * 历史周（只读）和正在测速 / 正在连时不提示 —— 那两种情况下卡片已经有别的反馈。
 */
object AutoFlowHint {

    enum class Action { NONE, REQUEST_NEARBY, REQUEST_LOCATION, OPEN_LOCATION_SETTINGS, CONNECT_WIFI, EDIT_SSID }

    data class Hint(
        val text: String,
        val action: Action = Action.NONE,
        val actionLabel: String = "",
        /** true = 真的把自动流程挡住了（用错误色）；false 只是说明性的。 */
        val blocked: Boolean = false
    )

    data class Input(
        val currentWeek: Boolean,
        val autoConnect: Boolean,
        val autoInspect: Boolean,
        /** WifiConnector.isSupported（Android 10+）。 */
        val supported: Boolean,
        /** Android 13+ 是否已授予 NEARBY_WIFI_DEVICES；13 以下为 true。 */
        val nearbyGranted: Boolean,
        val connecting: Boolean,
        val running: Boolean,
        /** 是否连着 WiFi（任意一个）。 */
        val connected: Boolean,
        /** 当前读到的 SSID；读不到为 null。 */
        val currentSsid: String?,
        /** 已连 WiFi 但读不到 SSID 时：是不是缺定位权限。 */
        val needsPermission: Boolean,
        /** 已连 WiFi 但读不到 SSID 时：是不是定位总开关关着（或两个都不是 = ROM 屏蔽）。 */
        val locationOff: Boolean,
        /** 本班登记的 SSID；没登记为 null / 空白。 */
        val expectedSsid: String?,
        /** 本班本周是否已有测速记录 / 归档截图。 */
        val hasNet: Boolean,
        val hasShot: Boolean
    )

    fun of(input: Input): Hint? {
        if (!input.currentWeek) return null
        if (input.running || input.connecting) return null

        if (!input.autoConnect && !input.autoInspect) {
            return Hint("「选班自动连 WiFi」和「自动测速并归档」都关闭了 —— 进班后手动连接、测试、归档")
        }

        val expected = SsidRules.normalize(input.expectedSsid.orEmpty())
        if (expected.isEmpty()) {
            return Hint(
                text = "还没设置本班 WiFi —— 自动连和自动测速都用不了，可手动填或从对应表导入",
                action = Action.EDIT_SSID,
                actionLabel = "手动设置",
                blocked = true
            )
        }

        // 已连接但读不到名字：先解释原因（这时候连没连对根本判不了）
        if (input.connected && input.currentSsid.isNullOrBlank()) {
            return when {
                input.needsPermission -> Hint(
                    text = "没有定位权限，读不到当前 WiFi 名 —— 无法确认是不是本班，自动测速不会启动",
                    action = Action.REQUEST_LOCATION,
                    actionLabel = "授予权限",
                    blocked = true
                )
                input.locationOff -> Hint(
                    text = "定位总开关关着，读不到当前 WiFi 名 —— 自动测速不会启动",
                    action = Action.OPEN_LOCATION_SETTINGS,
                    actionLabel = "打开定位",
                    blocked = true
                )
                else -> Hint(
                    text = "系统没返回当前 WiFi 名 —— 自动测速不会启动，可手动点「开始测试」",
                    blocked = true
                )
            }
        }

        val current = input.currentSsid?.trim().orEmpty()
        val onTarget = current.isNotEmpty() && current.equals(expected, ignoreCase = true)

        if (!onTarget) {
            if (!input.supported) {
                return Hint(
                    text = "系统低于 Android 10，不能在 App 内连 WiFi —— 请用「系统列表」手动连上「$expected」",
                    blocked = true
                )
            }
            if (input.autoConnect && !input.nearbyGranted) {
                return Hint(
                    text = "缺少「附近的设备」权限，自动连 WiFi 被系统挡住了",
                    action = Action.REQUEST_NEARBY,
                    actionLabel = "去授权",
                    blocked = true
                )
            }
            if (current.isNotEmpty()) {
                return Hint(
                    text = "当前连的是「$current」，不是本班「$expected」—— 自动测速不会启动",
                    action = Action.CONNECT_WIFI,
                    actionLabel = "连接本班 WiFi",
                    blocked = true
                )
            }
            if (!input.autoConnect && input.autoInspect) {
                return Hint(
                    text = "「选班自动连 WiFi」已关闭 —— 手动连上本班 WiFi「$expected」后仍会自动测速",
                    action = Action.CONNECT_WIFI,
                    actionLabel = "连接本班 WiFi"
                )
            }
            return Hint(
                text = "还没连上本班 WiFi「$expected」—— 连上后会自动测速并归档",
                action = Action.CONNECT_WIFI,
                actionLabel = "连接本班 WiFi"
            )
        }

        // 已经连在本班 WiFi 上
        if (!input.autoInspect) {
            return Hint("「自动测速并归档」已关闭 —— 手动点「开始测试」和「截图归档」")
        }
        if (input.hasNet && input.hasShot) {
            return Hint("本班本周已测过并归档，进班时自动流程会跳过")
        }
        return null
    }
}
