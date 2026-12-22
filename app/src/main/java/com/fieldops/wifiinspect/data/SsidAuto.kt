package com.fieldops.wifiinspect.data

import java.util.Locale

/**
 * 自动推导 SSID（1.36.0）：楼栋绑定前缀 + 楼层数字 + 楼层内序号，纯函数。
 *
 * 场景：楼栋、楼层都已经给班级设好（分组「惟勤楼 4楼」），学校预设里楼栋又绑了
 * SSID 前缀（`WQin`）—— 没手动改过的班就不用一个个填 WiFi 名，直接推出来：
 * 惟勤楼 4 楼第 4 个班 → `WQin-4-4`。
 *
 * 规则（和「按规律设 WiFi」的 `{p}{f}-{idx}` 同源，但这是**默认值**：不补零、不带「楼」字）：
 * 1. 分组要能被 [FloorPicker.parse] 拆出**楼栋 + 楼层**（手写路线 / 只设楼栋没设楼层 → 推不出，跳过）；
 * 2. 楼栋要绑了 SSID 前缀（[SchoolPresets.prefixOf]），前缀尾部 `-` 统一只留一个分隔符；
 * 3. 楼层里要能读出**唯一一段数字**（`4楼` / `4层` / `4F` / `4` → `4`；两段数字 / 没有数字 → 跳过）；
 * 4. 序号 = 同一个「前缀 + 楼层数字」的班里按**班级清单顺序**排第几个，从 1 起（不补零）——
 *    不同楼栋若绑了同一个前缀、又在同一层，序号接着数，不会撞号；
 * 5. 结果过 [SsidRules.validate]，非法（或万一撞号）就跳过 —— 宁可不给也不给错。
 *
 * 自动值只是**默认**：手动填过的班（[RoomMetaStore] 的 ssids）以手动为准，
 * 清掉手动值就回来自动（见 [effective]）。
 */
object SsidAuto {

    /**
     * 按班级清单顺序算每个可推导班的自动 SSID；推不出的班不在返回表里。
     *
     * @param classes 班级清单**原顺序**（序号按它数，调用方别先排序 / 分组）
     */
    fun derive(
        classes: List<RoomInfo>,
        groupMap: Map<String, String>,
        presets: SchoolPresets
    ): Map<String, String> {
        if (presets.isEmpty) return emptyMap()
        val out = LinkedHashMap<String, String>()
        val counters = HashMap<String, Int>()
        val taken = HashSet<String>()
        classes.forEach { room ->
            val group = RoomGroups.normalize(groupMap[room.id]) ?: return@forEach
            val selection = FloorPicker.parse(group, presets)
            val building = selection.building ?: return@forEach
            val floor = selection.floor ?: return@forEach
            val prefix = presets.prefixOf(building)?.trim()?.trimEnd('-') ?: return@forEach
            if (prefix.isEmpty()) return@forEach
            val floorNo = floorNumberOf(floor) ?: return@forEach

            val key = prefix.lowercase(Locale.ROOT) + "|" + floorNo
            val seq = (counters[key] ?: 0) + 1
            val ssid = "$prefix-$floorNo-$seq"
            if (SsidRules.validate(ssid) != null) return@forEach
            if (!taken.add(ssid.lowercase(Locale.ROOT))) return@forEach
            counters[key] = seq
            out[room.id] = ssid
        }
        return out
    }

    /** 楼层名 → 楼层数字：`4楼` / `4层` / `4F` / `4` → `4`；读不出唯一数字返回 null。 */
    fun floorNumberOf(floor: String?): String? {
        val runs = DIGITS.findAll(floor.orEmpty()).map { it.value }.toList()
        return runs.singleOrNull()
    }

    /** 生效 SSID：手动值优先，没手动填（null / 空白）用自动推导值。 */
    fun effective(manual: String?, auto: String?): String? =
        if (!manual.isNullOrBlank()) manual else auto

    private val DIGITS = Regex("\\d+")
}
