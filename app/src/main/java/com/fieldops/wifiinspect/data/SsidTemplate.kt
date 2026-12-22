package com.fieldops.wifiinspect.data

import java.util.Locale

/**
 * 按规律批量生成 SSID（1.15.0）。纯函数。
 *
 * 批量布 AP 的学校，一个楼层的 SSID 往往是同一个命名规律（`HYZ-3F-01`、`HY-3-01`）。
 * 先给班级设好楼层 / 路线分组（[RoomGroups]），再对这个分组套一个模板，
 * 48 个班就能一次填完 —— 不用逐个翻对应表。
 *
 * 模板里的占位符（认大小写小写写法）：
 * | 占位符 | 展开成 | 例（班级 `2601`，分组 `1号楼 2层`，层内第 1 个，1号楼绑前缀 `HYZ-`） |
 * |---|---|---|
 * | `{floor}` | 班级的楼层 / 路线分组名原文 | `1号楼 2层` |
 * | `{b}` | 分组拆出的**楼栋名**（1.35.0） | `1号楼` |
 * | `{f}` | 分组拆出的**楼层名**（去掉楼栋的部分，1.35.0） | `2层` |
 * | `{p}` | 该班楼栋**绑定的 SSID 前缀**（1.35.0） | `HYZ-` |
 * | `{code}` | 班号原文（去掉末尾「班」字） | `2601` |
 * | `{no}` | 班内序号，两位补零 | `01` |
 * | `{n}` | 班内序号，不补零 | `1` |
 * | `{idx}` | **楼层内**序号，两位补零（同一楼层 / 路线分组的班从 01 数起） | `01` |
 * | `{i}` | 楼层内序号，不补零 | `1` |
 *
 * 例：分组「3F」+ 模板 `HYZ-{floor}-{no}` → 3F 组的班依次得到 `HYZ-3F-01`、`HYZ-3F-02`…
 *
 * 1.35.0 起支持「全部楼层分组」一次生成：把设了分组的班**跨楼栋**一起套模板，
 * `{p}` / `{b}` / `{f}` 按每个班自己的楼栋取值（前缀取楼栋绑定，`FloorPicker.parse` 拆
 * 楼栋 / 楼层），`{idx}` / `{i}` 按楼层分组聚合重开 —— 单分组场景与原来逐组生成完全一致。
 * 拆不出楼栋（手写路线）、没绑前缀、只设楼栋没设楼层都会在该行报原因、不产出 SSID。
 *
 * 结果逐个过 [SsidRules.validate]；同一个组里两个班生成同一个 SSID 一定是模板填错了
 * （比如只写 `HYZ-{floor}`），也标成错误、不写入，而不是悄悄覆盖掉前一个。
 */
object SsidTemplate {

    /** 可用占位符，写在提示里。 */
    const val TOKENS = "{floor} {code} {no} {n} {idx} {i} {p} {b} {f}"

    /** 示例模板，给输入框当 placeholder。 */
    const val EXAMPLE = "HYZ-{floor}-{no}"

    data class Row(
        val room: RoomInfo,
        /** 生成的 SSID；这一行有错时为 null。 */
        val ssid: String?,
        val error: String?
    )

    data class Plan(
        /** 模板本身的问题（空的、不认识的占位符）；非空时没有任何可用行。 */
        val templateError: String?,
        val rows: List<Row>
    ) {
        val validRows: List<Row> get() = rows.filter { it.ssid != null }
        val hasWork: Boolean get() = templateError == null && validRows.isNotEmpty()
    }

    /**
     * 对 [rooms] 套 [template] 算一遍结果（只算不写）。
     *
     * @param groupOf 每个班的楼层 / 分组名；模板用到 `{floor}` 而这个班没有分组时，
     *   该行报「这个班还没设楼层/分组」—— 不会把 null 拼进 SSID 里。
     */
    fun plan(
        template: String,
        rooms: List<RoomInfo>,
        presets: SchoolPresets = SchoolPresets(),
        groupOf: (RoomInfo) -> String?
    ): Plan {
        val raw = template.trim()
        if (raw.isEmpty()) return Plan("先填命名规律，例如 $EXAMPLE", emptyList())

        val unknown = TOKEN.findAll(raw).map { it.groupValues[1] }
            .firstOrNull { it !in KNOWN }
        if (unknown != null) return Plan("不认识的占位符 {$unknown}，可用：$TOKENS", emptyList())

        val rows = ArrayList<Row>(rooms.size)
        // {idx}/{i} 是「楼层内序号」：同一楼层 / 路线分组的班从 01 数起 ——
        // 单分组场景和原来的整列顺序一致；「全部楼层分组」跨楼栋一次生成时每层自动重开
        val groupCounters = HashMap<String?, Int>()
        rooms.forEach { room ->
            val floor = RoomGroups.normalize(groupOf(room))
            val groupIndex = (groupCounters[floor] ?: 0) + 1
            groupCounters[floor] = groupIndex
            val digits = digitsOf(room.label)
            val no = digits?.let { (if (it.length <= 2) it else it.takeLast(2)).toIntOrNull() }
            val selection = floor?.let { FloorPicker.parse(it, presets) }

            val out = StringBuilder()
            var error: String? = null
            var cursor = 0
            TOKEN.findAll(raw).forEach { match ->
                out.append(raw, cursor, match.range.first)
                cursor = match.range.last + 1
                if (error == null) {
                    val value = when (match.groupValues[1]) {
                        "floor" -> floor.also { if (it == null) error = "这个班还没设楼层/分组" }
                        "code" -> digits.also { if (it == null) error = "班名里没有班号数字" }
                        "no" -> no?.let { String.format(Locale.US, "%02d", it) }
                            .also { if (it == null) error = "班名里没有班号数字" }
                        "n" -> no?.toString().also { if (it == null) error = "班名里没有班号数字" }
                        "idx" -> String.format(Locale.US, "%02d", groupIndex)
                        "i" -> groupIndex.toString()
                        // 1.35.0：{p} 楼栋绑定前缀 / {b} 楼栋名 / {f} 楼层名
                        "p" -> when {
                            floor == null -> null.also { error = "这个班还没设楼层/分组" }
                            selection?.building == null ->
                                null.also { error = "分组拆不出楼栋（手写路线取不了绑定前缀）" }
                            else -> FloorPicker.boundPrefix(presets, floor)
                                .also {
                                    if (it == null) error = "楼栋「${selection?.building}」没绑 SSID 前缀"
                                }
                        }
                        "b" -> when {
                            floor == null -> null.also { error = "这个班还没设楼层/分组" }
                            else -> selection?.building
                                .also { if (it == null) error = "分组拆不出楼栋（手写路线）" }
                        }
                        "f" -> when {
                            floor == null -> null.also { error = "这个班还没设楼层/分组" }
                            else -> selection?.floor.also {
                                if (it == null) {
                                    error = if (selection?.building == null) {
                                        "分组拆不出楼栋（手写路线）"
                                    } else {
                                        "这个班只设了楼栋没设楼层"
                                    }
                                }
                            }
                        }
                        else -> null
                    }
                    if (value != null) out.append(value)
                }
            }
            if (error == null) {
                out.append(raw, cursor, raw.length)
                val ssid = out.toString().trim()
                val invalid = SsidRules.validate(ssid)
                rows += if (invalid == null) Row(room, ssid, null) else Row(room, null, invalid)
            } else {
                rows += Row(room, null, error)
            }
        }

        // 同组两个班算出同一个 SSID：两边都标错（不能只废掉后一个，那会让人以为前一个没问题）
        val bySsid = rows.filter { it.ssid != null }.groupBy { it.ssid!!.lowercase(Locale.ROOT) }
        val checked = rows.map { row ->
            val same = row.ssid?.let { bySsid[it.lowercase(Locale.ROOT)] }
            if (same != null && same.size > 1) {
                val others = same.filter { it.room.id != row.room.id }
                    .joinToString("、") { it.room.fullName }
                row.copy(ssid = null, error = "与 $others 生成的 SSID 重复")
            } else {
                row
            }
        }
        return Plan(null, checked)
    }

    /** 班名里的数字部分：`2601` → `2601`、`1班` → `1`；「实验班」这种没有数字的返回 null。 */
    private fun digitsOf(label: String): String? {
        val core = label.removeSuffix("班").trim()
        if (core.isEmpty() || core.any { !it.isDigit() }) return null
        return core
    }

    private val TOKEN = Regex("\\{([A-Za-z]+)}")
    private val KNOWN = setOf("floor", "code", "no", "n", "idx", "i", "p", "b", "f")
}
