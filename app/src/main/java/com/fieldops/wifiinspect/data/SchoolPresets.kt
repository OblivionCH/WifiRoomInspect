package com.fieldops.wifiinspect.data

/**
 * 学校级预设（1.16.0）：**楼栋 / 楼层预设** + **SSID 前缀预设**。纯函数。
 *
 * 为什么要有预设：一个学校几十个班，现场的楼层 / 路线分组（「1号楼」「3楼」「东楼梯」）
 * 和 SSID 前缀（「HYZ-」）反复要写几十遍，手输既慢又容易出现多一个空格、
 * 大小写不一这种「看着一样、程序判成两个」的脏值。放到学校管理里设一次，
 * 之后填的时候点一下 / 下拉选就行。
 *
 * **两者都只是「输入快捷方式」，不是白名单**：
 * - 分组字段仍然可以手写任意合法值（现场发现新的路线随手填）；
 * - SSID 仍然可以输入不在预设里的前缀或完整名字（非标准 SSID 照样要能用）。
 *
 * 放学校级（`files/schools/s1/school-meta.json`）而不是班级级 `room-meta.json`：
 * 它是「这所学校怎么命名」的规则，所有班共用；换学校不串。
 */
data class SchoolPresets(
    /** 楼栋 / 楼层 / 路线预设，顺序即「预设」里的显示顺序。 */
    val buildings: List<String> = emptyList(),
    /** SSID 前缀预设（通常以 `-` 结尾，如 `HYZ-`）。 */
    val ssidPrefixes: List<String> = emptyList()
) {
    val isEmpty: Boolean get() = buildings.isEmpty() && ssidPrefixes.isEmpty()
}

object SchoolPresetRules {

    const val MAX_BUILDINGS = 30
    const val MAX_PREFIXES = 12

    private val WHITESPACE_RUN = Regex("\\s+")

    /** 控制字符（含 DEL / C1）：名称、前缀里都不许有，否则复制粘贴后界面看着正常、比对却对不上。 */
    private val CONTROL_CHARS = Regex("[\\p{Cntrl}]")

    /** 楼栋名 / 分组名规范化：首尾空白去掉、全角空格当普通空白、中间连续空白压成一个。 */
    fun normalizeBuilding(raw: String): String =
        raw.replace('\u3000', ' ').trim().replace(WHITESPACE_RUN, " ")

    /**
     * 前缀只去首尾空白（和 [SsidRules.normalize] 一致）：SSID 中间的空格 / 字符都是有意义的，
     * 不能像楼栋名那样压缩。
     */
    fun normalizePrefix(raw: String): String = SsidRules.normalize(raw)

    /** 通过返回 null；不通过返回一句能直接显示给人看的原因。 */
    fun validateBuilding(raw: String): String? {
        // 控制字符要在规范化**之前**看：normalizeBuilding 会把换行 / 制表符压成空格，
        // 规范化之后再查就永远查不到了（「1号\n楼」会悄悄变成「1号 楼」）
        if (CONTROL_CHARS.containsMatchIn(raw)) return "楼栋 / 楼层名里不能有控制字符"
        val value = normalizeBuilding(raw)
        if (value.isEmpty()) return "先填楼栋 / 楼层名"
        if (value.length > RoomGroups.MAX_LENGTH) {
            return "楼栋 / 楼层名最长 ${RoomGroups.MAX_LENGTH} 个字"
        }
        return null
    }

    /** 通过返回 null。前缀必须非空；总长同样受 SSID 的 32 字节上限约束。 */
    fun validatePrefix(raw: String): String? {
        if (CONTROL_CHARS.containsMatchIn(raw)) return "前缀里不能有控制字符"
        val value = normalizePrefix(raw)
        if (value.isEmpty()) return "先填 SSID 前缀"
        val bytes = value.toByteArray(Charsets.UTF_8).size
        if (bytes > SsidRules.MAX_BYTES) {
            return "前缀最长 ${SsidRules.MAX_BYTES} 字节（中文一个字算 3 字节），现在是 $bytes 字节"
        }
        return null
    }

    /** 添加结果：[error] 非空时 [items] 保持原样，界面只需显示错误。 */
    data class AddResult(val items: List<String>, val error: String? = null)

    fun addBuilding(existing: List<String>, raw: String): AddResult {
        validateBuilding(raw)?.let { return AddResult(existing, it) }
        val value = normalizeBuilding(raw)
        if (existing.size >= MAX_BUILDINGS) {
            return AddResult(existing, "最多设 $MAX_BUILDINGS 个楼栋 / 楼层预设")
        }
        if (existing.any { normalizeBuilding(it).equals(value, ignoreCase = true) }) {
            return AddResult(existing, "已经有「$value」了")
        }
        return AddResult(existing + value)
    }

    fun addPrefix(existing: List<String>, raw: String): AddResult {
        validatePrefix(raw)?.let { return AddResult(existing, it) }
        val value = normalizePrefix(raw)
        if (existing.size >= MAX_PREFIXES) {
            return AddResult(existing, "最多设 $MAX_PREFIXES 个前缀预设")
        }
        if (existing.any { normalizePrefix(it).equals(value, ignoreCase = true) }) {
            return AddResult(existing, "已经有「$value」这个前缀了")
        }
        return AddResult(existing + value)
    }

    /**
     * 清洗成能落盘的样子：去空白、丢掉空项、按忽略大小写去重（保留先出现的顺序）。
     * 不检查长度 / 数量 —— 那是 [validate] 的事，拆开是为了加载坏文件时也能尽量读出来。
     */
    fun clean(presets: SchoolPresets): SchoolPresets {
        fun cleanList(items: List<String>, normalize: (String) -> String): List<String> {
            val seen = HashSet<String>()
            val out = ArrayList<String>(items.size)
            items.forEach { raw ->
                val value = normalize(raw)
                if (value.isNotEmpty() && seen.add(value.lowercase(java.util.Locale.US))) out += value
            }
            return out
        }
        return SchoolPresets(
            buildings = cleanList(presets.buildings, ::normalizeBuilding),
            ssidPrefixes = cleanList(presets.ssidPrefixes, ::normalizePrefix)
        )
    }

    /** 整份校验（写入前用）：逐项合法、不重复、数量不超限。通过返回 null。空项会被忽略（[clean] 会丢掉它们）。 */
    fun validate(presets: SchoolPresets): String? {
        val buildings = presets.buildings.map { normalizeBuilding(it) }.filter { it.isNotEmpty() }
        if (buildings.size > MAX_BUILDINGS) {
            return "最多设 $MAX_BUILDINGS 个楼栋 / 楼层预设"
        }
        val buildingSeen = HashSet<String>()
        buildings.forEach { value ->
            validateBuilding(value)?.let { return it }
            if (!buildingSeen.add(value.lowercase(java.util.Locale.US))) {
                return "楼栋 / 楼层预设里有重复的「$value」"
            }
        }
        val prefixes = presets.ssidPrefixes.map { normalizePrefix(it) }.filter { it.isNotEmpty() }
        if (prefixes.size > MAX_PREFIXES) {
            return "最多设 $MAX_PREFIXES 个前缀预设"
        }
        val prefixSeen = HashSet<String>()
        prefixes.forEach { value ->
            validatePrefix(value)?.let { return it }
            if (!prefixSeen.add(value.lowercase(java.util.Locale.US))) {
                return "SSID 前缀预设里有重复的「$value」"
            }
        }
        return null
    }

    /**
     * 点一个前缀预设时怎么改当前输入（SSID / 命名模板通用）。
     *
     * - 当前为空 → 就是前缀本身（比如点了 `HYZ-`，接着打 `2501`）；
     * - 当前已经以某个**预设前缀**开头 → 把那个前缀换成刚点的（`HYZ-2501` 点 `HYX-`
     *   → `HYX-2501`；模板 `HYZ-{floor}-{no}` 同理）；
     * - 当前是手写的裸串 / 非预设前缀 → 直接在**最前面**加上刚点的前缀
     *   （`2501` 点 `HYZ-` → `HYZ-2501`）。非预设前缀不会被拦，用户仍可自由改写。
     */
    fun applyPrefix(current: String, prefix: String, known: List<String>): String {
        val p = normalizePrefix(prefix)
        if (p.isEmpty()) return current
        val value = current.trim()
        if (value.isEmpty()) return p
        if (value.startsWith(p, ignoreCase = true)) {
            return p + value.substring(p.length)
        }
        val matched = known
            .map { normalizePrefix(it) }
            .filter { it.isNotEmpty() && value.startsWith(it, ignoreCase = true) }
            .maxByOrNull { it.length }
        val rest = if (matched != null) value.substring(matched.length) else value
        return p + rest
    }

    /** 当前输入以哪个预设前缀开头（多个命中取最长，比如 `HYZ-` 和 `HYZ-1-`）；没有返回 null。 */
    fun activePrefix(current: String, known: List<String>): String? {
        val value = current.trim()
        if (value.isEmpty()) return null
        return known
            .map { normalizePrefix(it) }
            .filter { it.isNotEmpty() && value.startsWith(it, ignoreCase = true) }
            .maxByOrNull { it.length }
    }
}
