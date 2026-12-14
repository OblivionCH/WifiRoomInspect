package com.fieldops.wifiinspect.data

import java.time.LocalDate

/**
 * 把老清单里「高一 1班」这种写法，换成 `2601` 这种**年份 + 班号**的编码。
 *
 * 只算、不写盘：先算出完整方案给用户看，确认了才调
 * [ClassRepository.applyCodes]。四十八个班的班号一次性改掉，改错一个都得现场核对半天，
 * 所以宁可在这一步多一个预览。
 *
 * 三条不动的规矩：
 * - **`id` 一个都不改**。图片文件名和 manifest 的键都指着它，改一次老数据全成孤儿。
 * - 换不了的（「实验班」「已毕业的年级」「编码冲突」）**原样留着**，不猜。
 * - 已经是编码的跳过，重复执行结果为"无事可做"，不会越转越乱。
 */
object ClassMigration {

    /** 预览里的一行。 */
    data class Row(
        val id: String,
        val grade: String,
        /** 现在的班号。 */
        val from: String,
        /** 转成什么；null 表示这一条不转。 */
        val to: String?,
        /** 不转的原因，或者"无需改动"这种说明。转换成功时为 null。 */
        val note: String?
    )

    data class Plan(val rows: List<Row>) {

        /** id → 新班号。只含真要改的。 */
        val changes: Map<String, String> =
            rows.mapNotNull { row -> row.to?.let { row.id to it } }.toMap()

        val convertible: Int get() = changes.size
        val total: Int get() = rows.size
        val kept: Int get() = total - convertible

        /** 有事可做 = 至少有一个班能转。全转完了再点，这个值就是 false。 */
        val hasWork: Boolean get() = changes.isNotEmpty()
    }

    /**
     * 生成方案。
     *
     * [gradeNames] 是学制的年级名表（顺序即年级顺序），用来算「这个年级是几年级」——
     * 高一的入学年就是本学年，高二往前推一年，依此类推。
     */
    fun plan(rooms: List<RoomInfo>, today: LocalDate, gradeNames: List<String>): Plan {
        val academicYear = GradeRules.academicYearOf(today)
        // 同一个年级下新班号不能撞：高一「1班」和「01班」都会算成 2601，
        // 后一个只能留着让人自己处理
        val taken = HashMap<String, String>() // "年级|班号" → 先占住的那个班的名字
        val rows = ArrayList<Row>(rooms.size)

        rooms.forEach { room ->
            val label = room.label.trim()
            val gradeIndex = gradeNames.indexOf(room.grade)
            val classNo = trailingNumber(label)

            val blocked = when {
                GradeRules.parse(label) != null -> "已经是班号"
                gradeIndex < 0 -> "年级不在学制内"
                classNo == null -> "班号不是数字"
                else -> null
            }
            if (blocked != null) {
                rows += Row(room.id, room.grade, label, null, blocked)
                return@forEach
            }

            val code = GradeRules.format(academicYear - gradeIndex, classNo!!)
            if (code == label) {
                rows += Row(room.id, room.grade, label, null, "无需改动")
                return@forEach
            }

            val key = "${room.grade}|$code"
            val owner = taken[key]
            if (owner != null) {
                rows += Row(room.id, room.grade, label, null, "与「$owner」重复")
                return@forEach
            }
            taken[key] = label
            rows += Row(room.id, room.grade, label, code, null)
        }
        return Plan(rows)
    }

    /** 班名末尾的数字：「17班」→ 17、「1班」→ 1、「实验班」→ null。 */
    private fun trailingNumber(label: String): Int? {
        val core = label.removeSuffix("班").trim()
        val match = Regex("(\\d+)$").find(core) ?: return null
        return match.value.toIntOrNull()?.takeIf { it in 1..99 }
    }
}
