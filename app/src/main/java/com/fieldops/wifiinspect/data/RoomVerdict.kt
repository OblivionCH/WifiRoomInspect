package com.fieldops.wifiinspect.data

/**
 * 一个班本周的**巡检结论**。八个值，互斥，由 [RoomVerdicts.of] 现场算出来。
 *
 * 为什么不落盘：结论是「测速记录 + 归档截图 + 应连 SSID + 人工标记」四样东西的函
 * 数。落盘就意味着每次判定规则变化（比如延时门槛从 400ms 调到 300ms）都要迁移
 * 全量历史数据，而算出来只花几个字符串比较。
 *
 * 顺序按「现场看到它之后要做什么」排：越靠前越该马上处理。
 */
enum class RoomVerdict(
    /** 界面上显示的中文。和飞书单元格里的字保持一致，两处不要各写一套。 */
    val label: String,
    /** 飞书单元格里的前缀。文本格没有底色，颜色只能靠它。 */
    val emoji: String,
    val severity: Severity
) {
    /** 手机连不上这个班的 AP，连测试都开不了。需要去现场看设备。 */
    NO_SIGNAL("无信号", "📵", Severity.CRITICAL),

    /** 本周什么都没做。 */
    NOT_TESTED("未测", "", Severity.PENDING),

    /** 只导了截图，没实测 —— 图上可能是别的班的画面。 */
    ARCHIVED_ONLY("已归档未测", "🖼", Severity.PENDING),

    /** 测了但没归档：数据在，证据不在。 */
    TESTED_ONLY("已测未归档", "🖊", Severity.PENDING),

    /** 连上了 AP，公网不通。查认证 / 上联 / 出口。 */
    OFFLINE("连不上", "❌", Severity.CRITICAL),

    /**
     * 测速那一刻，连的不是这个班该连的 AP（落盘记录里的实测 SSID 与登记的应连 SSID 不符）。
     *
     * 这是唯一会**让假数据进表**的状态：站在 2501 门口却连着 2503 的 AP，
     * 测出来"正常"，报告上 2501 就是绿的，实际它根本没测。比「未测」危险得多。
     *
     * 1.20.0 起只看**测速时落盘的 SSID**（[NetSnapshot.ssid]），不再拿"手机现在
     * 连着谁"来判：准备测下一个班时手机本来就连着别的班的网，已测好的班不该因此变橙。
     */
    SSID_MISMATCH("串网", "🔶", Severity.WARNING),

    /** 通了但不达标：延时超 400ms 或下行低于 0.5Mbps（即 NetProbe 的 normal 为 false）。 */
    SLOW("网络差", "⚠️", Severity.WARNING),

    OK("正常", "✅", Severity.OK);

    /** 界面配色分档。分四档而不是逐值配色，是为了让 48 个格子一眼能扫出红黄灰绿。 */
    enum class Severity { CRITICAL, WARNING, PENDING, OK }
}

/**
 * 「结论」之外还要单独说的两件事。可以有多个，也可以都没有。
 *
 * 单独拎出来是因为它们**不改变结论**：网是好的、数据是齐的，只是有个配置缺口
 * 或者信号偏弱。混进 [RoomVerdict] 会让枚举翻倍，而且会盖掉真正的结论。
 */
enum class RoomFlag(val label: String) {
    /** 这个班从来没登记过「该连哪个 WiFi」，串网判断做不了。 */
    SSID_UNBOUND("未登记WiFi"),

    /** 连着，但信号偏弱（RSSI < -80dBm）。能测，但随时会掉。 */
    WEAK_SIGNAL("信号弱")
}

/**
 * 人工标记。和**测速结论**分开存，不共用一个字段。
 *
 * 为什么要分开：[RoomRecord.status] 是测速写的（正常 / 不正常），人工标记要是也
 * 写进去，测一次就会把「无信号」冲成「正常」，或者反过来标记盖掉真实测速结果 ——
 * 两个来源争一个字段，谁最后写谁赢，历史就不可信了。
 */
object RoomMarks {
    /** 手机连不上这个班的 AP，连测试都开不了。 */
    const val NO_SIGNAL = "NO_SIGNAL"
}

/**
 * 判定规则。纯函数，不碰磁盘、不碰 `org.json` —— 界面、飞书同步、状态图
 * 三处都调它，规则只此一份。
 */
object RoomVerdicts {

    /** 信号弱于这个值就打个标记。手机贴到 AP 上一般 -40 上下，隔一堵墙 -70 上下。 */
    const val WEAK_RSSI = -80

    /**
     * 算出结论。
     *
     * [testedSsid] 是**测速那一刻**实际连着的 WiFi 名，默认取记录里落盘的
     * [NetSnapshot.ssid]。**不传"现在连着谁"**（1.20.0）：手机揣着去测下一个班时
     * 当然连着别的班的 AP，用当前连接去判，会让 47 个已测好的班全变橙「串网」——
     * 它们的数据明明是当时连对网测出来的。真正会产出假数据的情况（测的时候连错了）
     * 已经由测速时写进记录的 `net.ssid` 留了证据，离线数据、飞书、状态图都能复现。
     * 旧记录没有 `net.ssid` 时判不出串网，不凭空指控。
     *
     * 顺序就是优先级，先命中的赢：
     * 1. 人工标记的无信号，盖过一切（这个班连测都没测成）
     * 2. 没记录 / 只归档，因为还没产生测速数据，后面几条判不了
     * 3. 连不上
     * 4. 串网（网通了才谈得上连错班）
     * 5. 网络差
     * 6. 测了没归档（网本身没问题，只是证据没留）
     *
     * [archivingShot]（1.31.0）：调用方**这一刻正在截图归档**（位图还没落盘）。
     * 结论行在归档截图的裁剪范围内，若仍按归档前算，截出来的图会永远带着
     * 「已测未归档」，保存完 App 上却变「正常」—— 图和状态对不上。传 true
     * 表示「这张图存完之后」的结论：hasShot 视为成立（TESTED_ONLY → OK、
     * NOT_TESTED → ARCHIVED_ONLY），其余判定（串网 / 网络差 / 无信号）不变。
     */
    fun of(
        record: RoomRecord?,
        expectedSsid: String? = null,
        testedSsid: String? = record?.net?.ssid,
        archivingShot: Boolean = false
    ): RoomVerdict {
        if (record?.mark == RoomMarks.NO_SIGNAL) return RoomVerdict.NO_SIGNAL

        val net = record?.net
        val hasShot = record?.shots?.isNotEmpty() == true || archivingShot
        if (net == null) {
            return if (hasShot) RoomVerdict.ARCHIVED_ONLY else RoomVerdict.NOT_TESTED
        }

        if (!net.online) return RoomVerdict.OFFLINE
        if (isMismatch(expectedSsid, testedSsid)) return RoomVerdict.SSID_MISMATCH
        if (!net.normal) return RoomVerdict.SLOW
        if (!hasShot) return RoomVerdict.TESTED_ONLY
        return RoomVerdict.OK
    }

    /**
     * 附加标记。只会返回**当前能确定**的那几个，不做猜测。
     */
    fun flags(record: RoomRecord?, expectedSsid: String?): Set<RoomFlag> {
        val flags = LinkedHashSet<RoomFlag>(2)
        // 没测过就谈不上"该连哪个网"没登记 —— 那只是还没开始，不是配置缺失
        if (record?.net != null && expectedSsid.isNullOrBlank()) flags += RoomFlag.SSID_UNBOUND
        val rssi = record?.net?.rssi
        if (rssi != null && rssi < WEAK_RSSI) flags += RoomFlag.WEAK_SIGNAL
        return flags
    }

    /**
     * 当前连的是不是**别的**班的 AP。
     *
     * 忽略大小写和首尾空白：SSID 本身大小写敏感，但现场录入和系统回显的差异，
     * 比真有两个只差大小写的热点要常见得多。这里宁可宽松 —— 标错了只是颜色，
     * 标漏了会让人以为绑定失效。
     *
     * **任一侧为空都返回 false（不算串网）**：没有基准就无从判断。
     * 注意这和"是不是匹配"不是一回事：界面高亮用的是"明确匹配"（两边都有值且相等），
     * 而这里问的是"能不能指控它连错了网"—— 证据不足就不能指控。
     */
    fun isMismatch(expectedSsid: String?, currentSsid: String?): Boolean {
        val expected = expectedSsid?.trim().orEmpty()
        val current = currentSsid?.trim().orEmpty()
        if (expected.isEmpty() || current.isEmpty()) return false
        return !expected.equals(current, ignoreCase = true)
    }

    /**
     * 两边都有值、且就是同一张网。界面用它决定要不要把副标题标成主色。
     *
     * 任一侧为空返回 false —— 这个和 [isMismatch] 的"证据不足"不同：
     * 没有 SSID 的格子不该被高亮成"核对通过"的样子。
     */
    fun ssidMatches(expectedSsid: String?, currentSsid: String?): Boolean {
        val expected = expectedSsid?.trim().orEmpty()
        val current = currentSsid?.trim().orEmpty()
        if (expected.isEmpty() || current.isEmpty()) return false
        return expected.equals(current, ignoreCase = true)
    }
}
