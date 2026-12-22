package com.fieldops.wifiinspect.data

import java.util.Locale

/**
 * 楼层 / 路线分组（1.15.0）。纯函数。
 *
 * 它是班级的**标签**（比如「3F」「东楼2层」「路线A」），存在 [RoomMetaStore] 的
 * `groups` 里，跟 SSID 一样是班级级属性、不随周变化。用途有两个：
 * - 列表页切换「按年级 / 按楼层·路线」分组显示（高楼层数多的学校，按楼层走更像巡检路线）
 * - [SsidTemplate] 的 `{floor}` 占位符：一个楼层里的 AP 名往往有规律，套同一个模板批量生成
 *
 * 分组顺序（1.24.0 起）：学校预设里设了楼栋时，**先按预设楼栋的顺序**（和「批量填入楼层分组」
 * 里拖动调整的楼栋顺序同一个来源 `SchoolPresets.buildings`），同一栋楼的分组再按名字里的
 * 数字自然排；不属于任何预设楼栋的手写分组排在预设楼栋之后，仍按数字自然排。
 * 没设预设时全部按数字自然排 —— 现场写分组名基本都是「1楼/2楼/10楼」或「3F/10F」，
 * 字典序会把 10 排到 2 前面。
 */
object RoomGroups {

    /** 没设分组的班在分组视图里归到这一节，永远排最后。 */
    const val UNGROUPED = "未分组"

    const val MAX_LENGTH = 16

    /** 去首尾空白；空串返回 null（= 未分组 / 清除）。 */
    fun normalize(raw: String?): String? {
        val value = raw?.trim().orEmpty()
        return value.ifEmpty { null }
    }

    /** 通过返回 null。空串合法（表示未分组）。 */
    fun validate(raw: String?): String? {
        val value = normalize(raw) ?: return null
        if (value.length > MAX_LENGTH) return "分组名最长 $MAX_LENGTH 个字"
        if (value.any { it.code < 0x20 }) return "分组名里不能有控制字符"
        return null
    }

    /**
     * 「批量填入楼层分组」网格里**显示哪些班**（1.32.0 引入，1.33.0 重定口径支持批量修正）。
     *
     * [showAll] = false（默认）：
     * - 没设置任何分组信息的班 —— 一直显示；
     * - 分组**属于选中楼栋**的班（楼栋名或「楼栋 楼层」都算，**楼层设没设都显示**）——
     *   选楼层后批量覆盖，就是批量补 / **改**楼层；
     * - 属于**其它楼栋**的班、手写路线（拆不出楼栋）不显示。
     * [showAll] = true：显示**全部班**（含其它楼栋 / 手写路线）—— 楼栋设错时把班
     * 改派到正确楼栋用；写入会**覆盖**现有分组，格子上亮出现有分组、已是写入值的
     * 格子由界面单独标记（防误覆盖）。
     *
     * [building] 为 null 且 !showAll 时只返回没设置分组的班。
     * 纯函数；重复 id 只留一个（清单被改出重复 id 时网格 key 不能撞）。
     */
    fun batchCandidates(
        classes: List<RoomInfo>,
        groupMap: Map<String, String>,
        building: String?,
        presets: SchoolPresets,
        showAll: Boolean = false
    ): List<RoomInfo> {
        if (showAll) return classes.distinctBy { it.id }
        return classes.filter { c ->
            val group = normalize(groupMap[c.id]) ?: return@filter true
            val target = building ?: return@filter false
            val parsedBuilding = FloorPicker.parse(group, presets).building ?: return@filter false
            SchoolPresetRules.normalizeBuilding(parsedBuilding)
                .equals(SchoolPresetRules.normalizeBuilding(target), ignoreCase = true)
        }.distinctBy { it.id }
    }

    data class Section(val name: String, val rooms: List<RoomInfo>)

    /**
     * 学校预设里定义的全部楼层 / 路线分组值（1.21.0）—— 给「按楼层 / 路线」分组视图和
     * 「按规律设 WiFi」的分组选择补上**尚未有班**的预设值，不再只列已经有人在用的。
     *
     * 取值口径和 [FloorPicker] 一致：
     * - 楼栋没配楼层 / 房间号子项 → 楼栋本身就是分组值（老学校那种「3楼」「东楼梯」）；
     * - 楼栋配了子项 → 每个「楼栋 + 楼层」组合（`1号楼 301`）。
     * 手写过的其它分组值仍从班级的 `groupOf` 里来，两边取并集。
     */
    fun presetNames(presets: SchoolPresets): List<String> {
        val out = LinkedHashSet<String>()
        presets.buildings.forEach { raw ->
            val building = SchoolPresetRules.normalizeBuilding(raw)
            if (building.isEmpty()) return@forEach
            val floors = presets.floorsOf(building)
            if (floors.isEmpty()) {
                out += building
            } else {
                floors.forEach { floor ->
                    FloorPicker.compose(building, floor)?.let { out += it }
                }
            }
        }
        return out.toList()
    }

    /**
     * 按分组把班级分节。没有分组的班归到最后的 [UNGROUPED]，不会丢。
     *
     * [presets]（1.21.0）：学校预设里定义、但还没有班归入的楼栋 / 路线也要成节（空节），
     * 这样「按楼层 / 路线」的分组视图用得上学校预设的值，而不是只显示已经有人在用的分组。
     * 空节按同样的自然序插在中间，「未分组」永远最后。
     *
     * 每个班在哪个分组由 [groupOf] 决定（界面传 `state::groupOf`）。
     */
    fun sections(
        classes: List<RoomInfo>,
        presets: SchoolPresets = SchoolPresets(),
        groupOf: (RoomInfo) -> String?
    ): List<Section> {
        val buckets = LinkedHashMap<String, MutableList<RoomInfo>>()
        classes.forEach { room ->
            val name = normalize(groupOf(room)) ?: UNGROUPED
            buckets.getOrPut(name) { ArrayList() } += room
        }
        // 预设值先建空桶，后面的排序和「未分组」兜底会一起排
        presetNames(presets).forEach { name ->
            val key = normalize(name) ?: return@forEach
            if (key != UNGROUPED) buckets.getOrPut(key) { ArrayList() }
        }
        val result = ArrayList<Section>(buckets.size)
        buckets.keys.filter { it != UNGROUPED }
            .sortedWith(orderFor(presets))
            .forEach { name -> result += Section(name, buckets.getValue(name)) }
        buckets[UNGROUPED]?.let { result += Section(UNGROUPED, it) }
        return result
    }

    /**
     * 可挑的分组名（不含未分组），按显示顺序排好 —— 给「按规律设 WiFi」挑分组用。
     *
     * [presets]（1.21.0）：预设里定义的分组值即使还没有班也列出来（选中会显示 0 个班），
     * 让用户看得见学校设过的楼栋 / 楼层；[BatchGroupDialog] 不传，仍只列已有分组。
     */
    fun names(
        classes: List<RoomInfo>,
        presets: SchoolPresets = SchoolPresets(),
        groupOf: (RoomInfo) -> String?
    ): List<String> =
        (classes.mapNotNull { normalize(groupOf(it)) } + presetNames(presets))
            .distinct()
            .sortedWith(orderFor(presets))

    /**
     * 1.24.0：分组显示顺序跟学校预设里的楼栋顺序走（和「批量填入楼层分组」拖出来的
     * 楼栋顺序同步）—— 属于预设楼栋的分组（「1号楼」「1号楼 101」）按 `buildings` 里的
     * 先后排，同一栋楼内、以及不属于任何预设楼栋的手写分组，仍按 [ORDER] 自然排。
     * 没设预设时就是原来的 [ORDER]。
     */
    private fun orderFor(presets: SchoolPresets): Comparator<String> {
        val buildingOrder = HashMap<String, Int>()
        presets.buildings.forEachIndexed { index, raw ->
            val key = SchoolPresetRules.normalizeBuilding(raw).lowercase(Locale.US)
            if (key.isNotEmpty()) buildingOrder.putIfAbsent(key, index)
        }
        if (buildingOrder.isEmpty()) return ORDER
        return Comparator { a, b ->
            val ra = buildingRank(a, presets, buildingOrder)
            val rb = buildingRank(b, presets, buildingOrder)
            if (ra != rb) ra.compareTo(rb) else ORDER.compare(a, b)
        }
    }

    /** 分组名属于预设里第几栋楼；认不出（手写路线）返回 [Int.MAX_VALUE] 排在最后。 */
    private fun buildingRank(name: String, presets: SchoolPresets, order: Map<String, Int>): Int {
        val building = FloorPicker.parse(name, presets).building ?: return Int.MAX_VALUE
        val key = SchoolPresetRules.normalizeBuilding(building).lowercase(Locale.US)
        return order[key] ?: Int.MAX_VALUE
    }

    /**
     * 自然排序键：**按名字里出现的所有数字逐段比较**（1.20.0 起）。
     *
     * 原来只比第一个数字，「1号楼 3楼」和「1号楼 10楼」第一段都是 1，只能退回字典序，
     * 10楼 会排到 3楼 前面。现在比数字序列 [1,3] < [1,10]；没有数字的名字（「东楼梯」）
     * 仍然排在所有带数字的分组之后，最后按名字兜底。
     */
    private val ORDER: Comparator<String> = Comparator { a, b ->
        val na = numbersOf(a)
        val nb = numbersOf(b)
        val aEmpty = na.isEmpty()
        val bEmpty = nb.isEmpty()
        if (aEmpty != bEmpty) return@Comparator if (aEmpty) 1 else -1
        for (i in 0 until minOf(na.size, nb.size)) {
            val cmp = na[i].compareTo(nb[i])
            if (cmp != 0) return@Comparator cmp
        }
        val sizeCmp = na.size.compareTo(nb.size)
        if (sizeCmp != 0) return@Comparator sizeCmp
        a.compareTo(b)
    }

    private fun numbersOf(name: String): List<Int> =
        NUMBER.findAll(name).mapNotNull { it.value.toIntOrNull() }.toList()

    private val NUMBER = Regex("\\d+")
}
