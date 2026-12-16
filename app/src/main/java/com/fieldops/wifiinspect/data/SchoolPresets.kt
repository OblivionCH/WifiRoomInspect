package com.fieldops.wifiinspect.data

/**
 * 学校级预设（1.16.0；1.20.0 加楼层层级与「楼层 → SSID 前缀」绑定）。
 * 纯函数，不碰磁盘。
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
 * 1.20.0 的两层结构：
 * - [buildings] 是**楼栋**（「1号楼」「实验楼」「东楼梯」都行 —— 楼栋和路线在这个字段里平级）；
 * - [floorsByBuilding] 是可选的**楼层 / 房间号**（「3楼」「3楼 301」「301」），挂在某栋楼下；
 *   没设子项的楼栋，选了楼栋本身就是分组值。
 * - [prefixByBuilding] 是可选绑定：多数学校一层楼只有一个 SSID 前缀，选楼栋（楼层）时
 *   顺手把 SSID 前缀也带上；同一层有多个前缀的学校不绑就行，仍然能点前缀胶囊手动选。
 *
 * 放学校级（`files/schools/s1/school-meta.json`）而不是班级级 `room-meta.json`：
 * 它是「这所学校怎么命名」的规则，所有班共用；换学校不串。
 */
data class SchoolPresets(
    /** 楼栋 / 路线预设，顺序即「预设」里的显示顺序。 */
    val buildings: List<String> = emptyList(),
    /** SSID 前缀预设（通常以 `-` 结尾，如 `HYZ-`）。 */
    val ssidPrefixes: List<String> = emptyList(),
    /** 楼栋 → 该楼栋的楼层 / 房间号选项（1.20.0）；没设的楼栋不在表里。 */
    val floorsByBuilding: Map<String, List<String>> = emptyMap(),
    /** 楼栋 → SSID 前缀（1.20.0，可选绑定）：选这个楼栋时顺手带上的唯一前缀。 */
    val prefixByBuilding: Map<String, String> = emptyMap()
) {
    val isEmpty: Boolean
        get() = buildings.isEmpty() && ssidPrefixes.isEmpty() &&
            floorsByBuilding.isEmpty() && prefixByBuilding.isEmpty()

    /** 某栋楼的楼层 / 房间号选项；没有返回空列表。 */
    fun floorsOf(building: String): List<String> {
        val key = SchoolPresetRules.normalizeBuilding(building)
        val hit = floorsByBuilding.entries.firstOrNull {
            SchoolPresetRules.normalizeBuilding(it.key).equals(key, ignoreCase = true)
        } ?: return emptyList()
        return hit.value
    }

    /** 某栋楼绑定的 SSID 前缀；没绑返回 null。 */
    fun prefixOf(building: String?): String? {
        val key = SchoolPresetRules.normalizeBuilding(building.orEmpty())
        if (key.isEmpty()) return null
        val hit = prefixByBuilding.entries.firstOrNull {
            SchoolPresetRules.normalizeBuilding(it.key).equals(key, ignoreCase = true)
        } ?: return null
        return SchoolPresetRules.normalizePrefix(hit.value).ifEmpty { null }
    }
}

object SchoolPresetRules {

    const val MAX_BUILDINGS = 30
    const val MAX_PREFIXES = 12
    const val MAX_FLOORS = 24

    /** 一键预设的楼层数（1.22.0）：教学楼默认 5 层，`1楼`…`5楼`，之后仍可手加 / 删。 */
    const val PRESET_FLOOR_COUNT = 5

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

    /** 楼层 / 房间号（楼栋的子项）校验。 */
    fun validateFloor(raw: String): String? {
        if (CONTROL_CHARS.containsMatchIn(raw)) return "楼层 / 房间号里不能有控制字符"
        val value = normalizeBuilding(raw)
        if (value.isEmpty()) return "先填楼层 / 房间号"
        if (value.length > RoomGroups.MAX_LENGTH) {
            return "楼层 / 房间号最长 ${RoomGroups.MAX_LENGTH} 个字"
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

    /** 给某栋楼加一个楼层 / 房间号子项的结果；[presets] 原样返回时看 [error]。 */
    data class PresetsResult(val presets: SchoolPresets, val error: String? = null)

    fun addFloor(presets: SchoolPresets, building: String, raw: String): PresetsResult {
        val key = normalizeBuilding(building)
        if (key.isEmpty()) return PresetsResult(presets, "先选楼栋")
        val canonical = presets.buildings.firstOrNull {
            normalizeBuilding(it).equals(key, ignoreCase = true)
        } ?: return PresetsResult(presets, "清单里没有「$key」这个楼栋")
        validateFloor(raw)?.let { return PresetsResult(presets, it) }
        val value = normalizeBuilding(raw)
        val existing = presets.floorsOf(canonical)
        if (existing.size >= MAX_FLOORS) {
            return PresetsResult(presets, "每栋楼最多设 $MAX_FLOORS 个楼层 / 房间号")
        }
        if (existing.any { normalizeBuilding(it).equals(value, ignoreCase = true) }) {
            return PresetsResult(presets, "「$canonical」里已经有「$value」了")
        }
        return PresetsResult(
            presets.copy(floorsByBuilding = presets.floorsByBuilding + (canonical to (existing + value)))
        )
    }

    /** 一键预设的楼层名：`1楼`、`2楼`…（共 [count] 个，上限 [MAX_FLOORS]）。 */
    fun presetFloorNames(count: Int = PRESET_FLOOR_COUNT): List<String> =
        (1..count.coerceIn(1, MAX_FLOORS)).map { "${it}楼" }

    /**
     * 给某栋楼**一键补上 `1楼`…`5楼`**（1.22.0）：已有的同名楼层跳过，一个都不缺时返回错误。
     *
     * 整批要么全加要么不加 —— 不会因为 3 楼已经手加过就只加半截；加完还能继续手加 `301` 这种房间号。
     */
    fun addPresetFloors(
        presets: SchoolPresets,
        building: String,
        count: Int = PRESET_FLOOR_COUNT
    ): PresetsResult {
        val key = normalizeBuilding(building)
        if (key.isEmpty()) return PresetsResult(presets, "先选楼栋")
        val canonical = presets.buildings.firstOrNull {
            normalizeBuilding(it).equals(key, ignoreCase = true)
        } ?: return PresetsResult(presets, "清单里没有「$key」这个楼栋")
        val existing = presets.floorsOf(canonical)
        val names = presetFloorNames(count)
        val toAdd = names.filter { name ->
            existing.none { normalizeBuilding(it).equals(name, ignoreCase = true) }
        }
        if (toAdd.isEmpty()) {
            return PresetsResult(presets, "「$canonical」已经有 ${names.first()}~${names.last()} 了")
        }
        if (existing.size + toAdd.size > MAX_FLOORS) {
            return PresetsResult(presets, "每栋楼最多设 $MAX_FLOORS 个楼层 / 房间号")
        }
        return PresetsResult(
            presets.copy(floorsByBuilding = presets.floorsByBuilding + (canonical to (existing + toAdd)))
        )
    }

    /**
     * 切换「楼栋 → SSID 前缀」绑定：点已绑的那个前缀 = 解绑，点别的 = 换成它（一栋楼只绑一个前缀）。
     * 楼栋或前缀不在预设里时原样返回。
     */
    fun togglePrefixBinding(presets: SchoolPresets, building: String, prefix: String): SchoolPresets {
        val buildingKey = normalizeBuilding(building)
        val prefixKey = normalizePrefix(prefix)
        if (buildingKey.isEmpty() || prefixKey.isEmpty()) return presets
        val canonicalBuilding = presets.buildings.firstOrNull {
            normalizeBuilding(it).equals(buildingKey, ignoreCase = true)
        } ?: return presets
        val canonicalPrefix = presets.ssidPrefixes.firstOrNull {
            normalizePrefix(it).equals(prefixKey, ignoreCase = true)
        } ?: return presets
        val current = presets.prefixByBuilding[canonicalBuilding]
        val next = if (current != null &&
            normalizePrefix(current).equals(canonicalPrefix, ignoreCase = true)
        ) {
            presets.prefixByBuilding - canonicalBuilding
        } else {
            presets.prefixByBuilding + (canonicalBuilding to canonicalPrefix)
        }
        return presets.copy(prefixByBuilding = next)
    }

    /**
     * 按用户拖出来的顺序重排楼栋（1.24.0）：只改 [SchoolPresets.buildings] 的顺序，
     * 楼层 / 前缀绑定挂的是楼栋名，不变。
     *
     * 传进来的顺序里认不出的名字忽略、重复的只留第一次；原预设里没提到的楼栋按原顺序补在末尾，
     * 保证不会因为一次拖拽丢楼栋。
     */
    fun reorderBuildings(presets: SchoolPresets, ordered: List<String>): SchoolPresets {
        val byKey = LinkedHashMap<String, String>()
        presets.buildings.forEach { building ->
            val key = normalizeBuilding(building).lowercase(java.util.Locale.US)
            if (key.isNotEmpty()) byKey.putIfAbsent(key, building)
        }
        val next = ArrayList<String>(presets.buildings.size)
        val used = HashSet<String>()
        ordered.forEach { raw ->
            val key = normalizeBuilding(raw).lowercase(java.util.Locale.US)
            val canonical = byKey[key] ?: return@forEach
            if (used.add(key)) next += canonical
        }
        presets.buildings.forEach { building ->
            val key = normalizeBuilding(building).lowercase(java.util.Locale.US)
            if (key.isNotEmpty() && used.add(key)) next += building
        }
        return presets.copy(buildings = next)
    }

    /** 删除楼栋：挂在它下面的楼层和前缀绑定一起清掉（不留孤儿配置）。 */
    fun removeBuilding(presets: SchoolPresets, building: String): SchoolPresets {
        val key = normalizeBuilding(building)
        return presets.copy(
            buildings = presets.buildings.filterNot { it == building },
            floorsByBuilding = presets.floorsByBuilding.filterKeys { it != building },
            prefixByBuilding = presets.prefixByBuilding.filterKeys {
                normalizeBuilding(it) != key
            }
        )
    }

    /** 删除某个楼层 / 房间号子项。 */
    fun removeFloor(presets: SchoolPresets, building: String, floor: String): SchoolPresets {
        val key = normalizeBuilding(building)
        val canonical = presets.buildings.firstOrNull {
            normalizeBuilding(it).equals(key, ignoreCase = true)
        } ?: return presets
        val remaining = presets.floorsOf(canonical).filterNot { it == floor }
        val nextFloors = if (remaining.isEmpty()) {
            presets.floorsByBuilding - canonical
        } else {
            presets.floorsByBuilding + (canonical to remaining)
        }
        return presets.copy(floorsByBuilding = nextFloors)
    }

    /** 删除前缀：指向它的楼栋绑定一起清掉。 */
    fun removePrefix(presets: SchoolPresets, prefix: String): SchoolPresets {
        val key = normalizePrefix(prefix)
        return presets.copy(
            ssidPrefixes = presets.ssidPrefixes.filterNot { it == prefix },
            prefixByBuilding = presets.prefixByBuilding.filterValues {
                !normalizePrefix(it).equals(key, ignoreCase = true)
            }
        )
    }

    /**
     * 清洗成能落盘的样子：去空白、丢掉空项、按忽略大小写去重（保留先出现的顺序）。
     * 不检查长度 / 数量 —— 那是 [validate] 的事，拆开是为了加载坏文件时也能尽量读出来。
     *
     * 楼层表和前缀绑定会把键 / 值对齐到 [buildings] / [ssidPrefixes] 里的**规范写法**；
     * 指向已不存在楼栋 / 前缀的配置直接丢掉，不报错。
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
        val buildings = cleanList(presets.buildings, ::normalizeBuilding)
        val prefixes = cleanList(presets.ssidPrefixes, ::normalizePrefix)
        val buildingByKey = buildings.associateBy { it.lowercase(java.util.Locale.US) }
        val prefixByKey = prefixes.associateBy { it.lowercase(java.util.Locale.US) }

        val floors = LinkedHashMap<String, List<String>>()
        presets.floorsByBuilding.forEach { (rawKey, rawFloors) ->
            val building = buildingByKey[normalizeBuilding(rawKey).lowercase(java.util.Locale.US)] ?: return@forEach
            val cleaned = cleanList(rawFloors, ::normalizeBuilding)
            if (cleaned.isNotEmpty()) floors[building] = cleaned
        }
        val bindings = LinkedHashMap<String, String>()
        presets.prefixByBuilding.forEach { (rawKey, rawPrefix) ->
            val building = buildingByKey[normalizeBuilding(rawKey).lowercase(java.util.Locale.US)] ?: return@forEach
            val prefix = prefixByKey[normalizePrefix(rawPrefix).lowercase(java.util.Locale.US)] ?: return@forEach
            bindings[building] = prefix
        }
        return SchoolPresets(
            buildings = buildings,
            ssidPrefixes = prefixes,
            floorsByBuilding = floors,
            prefixByBuilding = bindings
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
        val buildingKeys = buildings.map { it.lowercase(java.util.Locale.US) }.toSet()
        presets.floorsByBuilding.forEach { (rawKey, rawFloors) ->
            val key = normalizeBuilding(rawKey)
            if (key.lowercase(java.util.Locale.US) !in buildingKeys) {
                return "楼层 / 房间号挂在不存在的楼栋「$key」上"
            }
            val floors = rawFloors.map { normalizeBuilding(it) }.filter { it.isNotEmpty() }
            if (floors.size > MAX_FLOORS) {
                return "「$key」最多设 $MAX_FLOORS 个楼层 / 房间号"
            }
            val seen = HashSet<String>()
            floors.forEach { value ->
                validateFloor(value)?.let { return it }
                if (!seen.add(value.lowercase(java.util.Locale.US))) {
                    return "「$key」的楼层 / 房间号里有重复的「$value」"
                }
            }
        }
        val prefixKeys = prefixes.map { it.lowercase(java.util.Locale.US) }.toSet()
        presets.prefixByBuilding.forEach { (rawKey, rawPrefix) ->
            val key = normalizeBuilding(rawKey)
            if (key.lowercase(java.util.Locale.US) !in buildingKeys) {
                return "SSID 前缀绑在不存在的楼栋「$key」上"
            }
            val prefix = normalizePrefix(rawPrefix)
            if (prefix.isEmpty()) return "「$key」绑定的前缀不能为空"
            validatePrefix(prefix)?.let { return it }
            if (prefix.lowercase(java.util.Locale.US) !in prefixKeys) {
                return "「$key」绑定的前缀「$prefix」不在前缀预设里"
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

/**
 * 班级所属位置的「楼栋 → 楼层 / 房间号」层级解析（1.20.0）。
 *
 * 班级的分组仍是一个字符串（存在 `room-meta.json` 的 `groups` 里，列表分组、
 * 飞书、状态图、网络测试卡都读它）。预设里给一栋楼配了子项时，分组名写成
 * 「楼栋 楼层」——比如 `1号楼 301`；没配子项的楼栋/路线，分组名就是它自己（`3楼`）。
 *
 * 这里负责「字符串 ↔ 楼栋 + 楼层」互转，UI 和单测用同一份规则：
 * 解析永远按最长楼栋名匹配，楼栋名里带空格也不会切错。
 */
object FloorPicker {

    data class Selection(val building: String? = null, val floor: String? = null)

    fun compose(building: String?, floor: String?): String? {
        val b = SchoolPresetRules.normalizeBuilding(building.orEmpty())
        val f = SchoolPresetRules.normalizeBuilding(floor.orEmpty())
        return when {
            b.isEmpty() && f.isEmpty() -> null
            f.isEmpty() -> b
            b.isEmpty() -> f
            else -> "$b $f"
        }
    }

    /**
     * 把已保存的分组名拆回楼栋 / 楼层。
     *
     * 分组名恰好等于某栋楼（忽略大小写）→ 只选中楼栋；
     * 以「楼栋 + 空格」开头 → 楼栋 + 剩余的楼层 / 房间号；
     * 都对不上（手写的路线名）→ 两个都空，界面仍把原文放在输入框里。
     */
    fun parse(group: String?, presets: SchoolPresets): Selection {
        val value = SchoolPresetRules.normalizeBuilding(group.orEmpty())
        if (value.isEmpty()) return Selection()
        val buildings = presets.buildings
            .map { SchoolPresetRules.normalizeBuilding(it) }
            .filter { it.isNotEmpty() }
            .sortedByDescending { it.length }
        buildings.forEach { building ->
            if (value.equals(building, ignoreCase = true)) return Selection(building = building)
            if (value.length > building.length &&
                value.startsWith(building, ignoreCase = true) &&
                value[building.length] == ' '
            ) {
                val rest = value.substring(building.length + 1).trim()
                if (rest.isNotEmpty()) return Selection(building = building, floor = rest)
            }
        }
        return Selection()
    }

    /**
     * 只取楼栋部分（1.30.0）：分组信息显示时只到楼栋即可。
     *
     * 能按预设拆出楼栋（「1号楼 3楼」「1号楼」）→ 返回楼栋；
     * 手写路线 / 纯楼层（「东楼梯」「3楼」）对不上任何预设楼栋 → 原样返回，不把内容吞掉；
     * 空 / 全空白 → null（调用方整行不画）。
     */
    fun buildingOnly(group: String?, presets: SchoolPresets): String? {
        val value = SchoolPresetRules.normalizeBuilding(group.orEmpty())
        if (value.isEmpty()) return null
        return parse(value, presets).building ?: value
    }

    /** 某栋楼的楼层 / 房间号选项；没选楼栋或这栋楼没配子项时为空。 */
    fun options(presets: SchoolPresets, building: String?): List<String> =
        if (building.isNullOrBlank()) emptyList() else presets.floorsOf(building)

    /** 这个分组对应的楼栋绑了哪个 SSID 前缀（也认「楼栋 楼层」写法的分组名）。 */
    fun boundPrefix(presets: SchoolPresets, group: String?): String? {
        val selection = parse(group, presets)
        val building = selection.building ?: return null
        return presets.prefixOf(building)
    }

    /** 按规律设 WiFi 时，用楼栋绑定的前缀给模板打个底：`HYZ-` → `HYZ-{code}`。 */
    fun templateForPrefix(prefix: String): String = SchoolPresetRules.normalizePrefix(prefix) + "{code}"

    /**
     * 选楼层时顺手把 SSID 的前缀带上（1.20.0），只动「空值」或「已用另一个预设前缀」的输入：
     * - SSID 还空着 → 直接变成这个前缀，接着打班号；
     * - SSID 已经以某个**预设前缀**开头 → 把旧前缀换成楼层绑定的那个；
     * - SSID 是手写的自定义名字（不匹配任何预设前缀）→ **不动它**，免得把例外网络改坏。
     * - 已经以绑定前缀开头 → 保持原样。
     */
    fun applyBoundPrefix(ssid: String, prefix: String?, known: List<String>): String {
        val p = SchoolPresetRules.normalizePrefix(prefix.orEmpty())
        if (p.isEmpty()) return ssid
        val value = ssid.trim()
        if (value.isEmpty()) return p
        if (value.startsWith(p, ignoreCase = true)) return ssid
        val active = SchoolPresetRules.activePrefix(value, known) ?: return ssid
        return p + value.substring(active.length)
    }
}
