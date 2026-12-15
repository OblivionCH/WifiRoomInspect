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
 * | 占位符 | 展开成 | 例（班级 `2601`，在分组 `3F`，组内第 1 个） |
 * |---|---|---|
 * | `{floor}` | 班级的楼层 / 路线分组名 | `3F` |
 * | `{code}` | 班号原文（去掉末尾「班」字） | `2601` |
 * | `{no}` | 班内序号，两位补零 | `01` |
 * | `{n}` | 班内序号，不补零 | `1` |
 * | `{idx}` | 组内序号，两位补零（按清单顺序从 01 起） | `01` |
 * | `{i}` | 组内序号，不补零 | `1` |
 *
 * 例：分组「3F」+ 模板 `HYZ-{floor}-{no}` → 3F 组的班依次得到 `HYZ-3F-01`、`HYZ-3F-02`…
 *
 * 结果逐个过 [SsidRules.validate]；同一个组里两个班生成同一个 SSID 一定是模板填错了
 * （比如只写 `HYZ-{floor}`），也标成错误、不写入，而不是悄悄覆盖掉前一个。
 */
object SsidTemplate {

    /** 可用占位符，写在提示里。 */
    const val TOKENS = "{floor} {code} {no} {n} {idx} {i}"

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
    fun plan(template: String, rooms: List<RoomInfo>, groupOf: (RoomInfo) -> String?): Plan {
        val raw = template.trim()
        if (raw.isEmpty()) return Plan("先填命名规律，例如 $EXAMPLE", emptyList())

        val unknown = TOKEN.findAll(raw).map { it.groupValues[1] }
            .firstOrNull { it !in KNOWN }
        if (unknown != null) return Plan("不认识的占位符 {$unknown}，可用：$TOKENS", emptyList())

        val rows = ArrayList<Row>(rooms.size)
        rooms.forEachIndexed { index, room ->
            val floor = RoomGroups.normalize(groupOf(room))
            val digits = digitsOf(room.label)
            val no = digits?.let { (if (it.length <= 2) it else it.takeLast(2)).toIntOrNull() }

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
                        "idx" -> String.format(Locale.US, "%02d", index + 1)
                        "i" -> (index + 1).toString()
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
    private val KNOWN = setOf("floor", "code", "no", "n", "idx", "i")
}
