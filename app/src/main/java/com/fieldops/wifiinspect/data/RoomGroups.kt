package com.fieldops.wifiinspect.data

/**
 * 楼层 / 路线分组（1.15.0）。纯函数。
 *
 * 它是班级的**标签**（比如「3F」「东楼2层」「路线A」），存在 [RoomMetaStore] 的
 * `groups` 里，跟 SSID 一样是班级级属性、不随周变化。用途有两个：
 * - 列表页切换「按年级 / 按楼层·路线」分组显示（高楼层数多的学校，按楼层走更像巡检路线）
 * - [SsidTemplate] 的 `{floor}` 占位符：一个楼层里的 AP 名往往有规律，套同一个模板批量生成
 *
 * 为什么分组顺序按名字里**第一个数字**自然排：现场写分组名基本都是「1楼/2楼/10楼」
 * 或「3F/10F」，字典序会把 10 排到 2 前面。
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

    data class Section(val name: String, val rooms: List<RoomInfo>)

    /**
     * 按分组把班级分节。没有分组的班归到最后的 [UNGROUPED]，不会丢。
     *
     * 每个班在哪个分组由 [groupOf] 决定（界面传 `state::groupOf`）。
     */
    fun sections(classes: List<RoomInfo>, groupOf: (RoomInfo) -> String?): List<Section> {
        val buckets = LinkedHashMap<String, MutableList<RoomInfo>>()
        classes.forEach { room ->
            val name = normalize(groupOf(room)) ?: UNGROUPED
            buckets.getOrPut(name) { ArrayList() } += room
        }
        val result = ArrayList<Section>(buckets.size)
        buckets.keys.filter { it != UNGROUPED }
            .sortedWith(ORDER)
            .forEach { name -> result += Section(name, buckets.getValue(name)) }
        buckets[UNGROUPED]?.let { result += Section(UNGROUPED, it) }
        return result
    }

    /** 已经用到的分组名（不含未分组），按显示顺序排好 —— 给「按规律设 WiFi」挑分组用。 */
    fun names(classes: List<RoomInfo>, groupOf: (RoomInfo) -> String?): List<String> =
        classes.mapNotNull { normalize(groupOf(it)) }.distinct()
            .sortedWith(ORDER)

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
