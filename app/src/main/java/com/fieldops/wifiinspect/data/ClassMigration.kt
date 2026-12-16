package com.fieldops.wifiinspect.data

import java.time.LocalDate
import java.util.Locale

/**
 * 班级显示名的批量整理：**手写班名（`1班`）⇄ 班号编码（`2601`）**，以及**批量移入某个年级**。
 *
 * 只算、不写盘：先算出完整方案给用户看，确认了才调
 * [ClassRepository.applyCodes]。几十个班的班号一次性改掉，改错一个都得现场核对半天，
 * 所以宁可在这一步多一个预览。
 *
 * 三种转换（1.20.0 起互转）：
 * - **TO_CODE**：`高一 1班` → `2601`（入学年 = 当前学年 - 年级序号，`assign` 年级从编码自动推）
 * - **TO_LABEL**：`2601` → `高一 1班`（把当前推出来的年级写成人工年级钉住，班号还原成「1班」）
 * - **MOVE_GRADE**：选中若干班，移进指定年级（手写班名改人工年级；编码班按新年级的入学年重算编码）
 *
 * 三条不动的规矩：
 * - **`id` 一个都不改**。图片文件名和 manifest 的键都指着它，改一次老数据全成孤儿。
 * - 转不了的（「实验班」「已毕业的年级」「编码冲突」）**原样留着**，不猜。
 * - 已经是目标形式的跳过，重复执行结果为"无事可做"，不会越转越乱。
 */
object ClassMigration {

    /** 这次方案要做什么。 */
    enum class Direction {
        /** 手写班名 → 班号编码（`1班` → `2601`）。 */
        TO_CODE,

        /** 班号编码 → 手写班名（`2601` → `1班`，年级钉在当前推出来的那个年级上）。 */
        TO_LABEL,

        /** 批量把选中的班移进某个年级（手写班改人工年级；编码班重算编码）。 */
        MOVE_GRADE
    }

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

    /**
     * 一次转换方案。
     *
     * [changes] 是 id → 新班号（每个成功转换的班一条，TO_LABEL / MOVE_GRADE 里
     * 手写班名可能"班号不变、只改年级" —— 也放进来，这样 [convertible] 数得准）；
     * [grades] 是对应的新人工年级：`null` = 年级跟随编码推演，非空 = 钉住。
     */
    data class Plan(
        val rows: List<Row>,
        val changes: Map<String, String>,
        val grades: Map<String, String?> = emptyMap(),
        val direction: Direction = Direction.TO_CODE
    ) {

        val convertible: Int get() = changes.size
        val total: Int get() = rows.size
        val kept: Int get() = total - convertible

        /** 有事可做 = 至少有一个班能转。全转完了再点，这个值就是 false。 */
        val hasWork: Boolean get() = changes.isNotEmpty()
    }

    /**
     * 生成「手写 → 编码」方案。
     *
     * [gradeNames] 是学制的年级名表（顺序即年级顺序），用来算「这个年级是几年级」——
     * 高一的入学年就是本学年，高二往前推一年，依此类推。
     */
    fun plan(rooms: List<RoomInfo>, today: LocalDate, gradeNames: List<String>): Plan {
        val academicYear = GradeRules.academicYearOf(today)
        // 同一个年级下新班号不能撞：高一「1班」和「01班」都会算成 2601，
        // 后一个只能留着让人自己处理。
        // 1.21.0：**已经是编码的班先占住位置**。以前只记本次转成功的，混合数据里
        // 高一已有 2601、又有一个手写「1班」时，「1班」会被转成 2601 —— 同一级里
        // 出现两个 2601（转回手写时就看得出重复了）。现在先占位，手写那个标「重复」。
        val taken = HashMap<String, String>() // "年级|班号" → 先占住的那个班的名字
        rooms.forEach { room ->
            val label = room.label.trim()
            val parsed = GradeRules.parse(label) ?: return@forEach
            taken.putIfAbsent("${room.grade}|${parsed.text}", label)
        }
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
        val changes = LinkedHashMap<String, String>()
        rows.forEach { row -> if (row.to != null) changes[row.id] = row.to!! }
        return Plan(rows, changes, emptyMap(), Direction.TO_CODE)
    }

    /**
     * 生成「编码 → 手写班名」方案（1.20.0）。
     *
     * `2601` 在 2026 学年推出来是高一 → 变成 `高一 1班`，并把「高一」写成这个班的
     * **人工年级**：手写班名不会随学年自动滚（那是「年号+班号」的好处），但归属年级
     * 必须原地保留 —— 否则转回来全班掉进「未分组」，得一个个重新加。
     *
     * 已毕业 / 未入学 / 未分组的班没有可挂的年级，不转；同年级已有同班号的手写班也不转。
     */
    fun planBack(rooms: List<RoomInfo>, today: LocalDate, gradeNames: List<String>): Plan {
        // 已经是手写的班先占住「年级 + 班号」：编码班转回来撞到它就不能转
        val taken = HashMap<String, String>()
        rooms.forEach { room ->
            val label = room.label.trim()
            if (GradeRules.parse(label) == null) {
                taken.putIfAbsent(slotKey(room.grade, label), label)
            }
        }
        val rows = ArrayList<Row>(rooms.size)
        val changes = LinkedHashMap<String, String>()
        val grades = LinkedHashMap<String, String?>()

        rooms.forEach { room ->
            val label = room.label.trim()
            val parsed = GradeRules.parse(label)
            if (parsed == null) {
                rows += Row(room.id, room.grade, label, null, "已经是手写班名")
                return@forEach
            }
            val grade = room.grade.trim()
            // "null" 是老版本在 Android 上读 JSON null 得到的字面量（见 ClassRepository.optText）；
            // 存值层已修正，这里再挡一道，免得把「null」当成一个真年级钉下去
            val blocked = when {
                grade == GradeRules.GRADUATED_LABEL ||
                    grade == GradeRules.NOT_STARTED_LABEL ||
                    grade.isEmpty() ||
                    grade == "null" ||
                    grade == GradeRules.UNGROUPED_LABEL -> "这个班现在没有可挂的年级"
                else -> null
            }
            if (blocked != null) {
                rows += Row(room.id, room.grade, label, null, blocked)
                return@forEach
            }
            val target = "${parsed.classNo}班"
            val key = slotKey(grade, target)
            val owner = taken[key]
            if (owner != null) {
                rows += Row(room.id, room.grade, label, null, "与「$owner」重复")
                return@forEach
            }
            taken[key] = label
            rows += Row(room.id, room.grade, label, target, null)
            changes[room.id] = target
            grades[room.id] = grade
        }
        return Plan(rows, changes, grades, Direction.TO_LABEL)
    }

    /**
     * 生成「把选中的班移进 [targetGrade]」方案（1.20.0）。
     *
     * - **手写班名**（`1班` / `实验班`）：班号不变，人工年级改成 [targetGrade]；
     * - **编码班号**（`2601`）：入学年改成 [targetGrade] 对应的那一年（`2601` → 高二 `2501`），
     *   班内序号不变、年级跟随编码自动推。
     *
     * [allRooms] 用来检查目标年级里**已有的**班会不会撞班号（没选中的班也算）；
     * [ids] 是这次要移的班。目标年级只能是学制表里的年级（`已毕业` 这类分组不能当目标）。
     */
    fun planMoveToGrade(
        allRooms: List<RoomInfo>,
        ids: Set<String>,
        targetGrade: String,
        today: LocalDate,
        gradeNames: List<String>
    ): Plan {
        val academicYear = GradeRules.academicYearOf(today)
        val targetIndex = gradeNames.indexOf(targetGrade)
        val taken = HashMap<String, String>()
        allRooms.forEach { room ->
            if (room.id in ids || room.grade != targetGrade) return@forEach
            taken.putIfAbsent(slotKey(targetGrade, room.label.trim()), room.label.trim())
        }
        val rows = ArrayList<Row>()
        val changes = LinkedHashMap<String, String>()
        val grades = LinkedHashMap<String, String?>()

        allRooms.filter { it.id in ids }.forEach { room ->
            val label = room.label.trim()
            if (room.grade == targetGrade) {
                rows += Row(room.id, room.grade, label, null, "已经在这个年级")
                return@forEach
            }
            if (targetIndex < 0) {
                rows += Row(room.id, room.grade, label, null, "目标年级不在清单里")
                return@forEach
            }
            val parsed = GradeRules.parse(label)
            if (parsed != null) {
                val newCode = GradeRules.format(academicYear - targetIndex, parsed.classNo)
                if (newCode == label) {
                    rows += Row(room.id, room.grade, label, null, "已经在这个年级")
                    return@forEach
                }
                val key = "$targetGrade|no:${parsed.classNo}"
                val owner = taken[key]
                if (owner != null) {
                    rows += Row(room.id, room.grade, label, null, "与「$owner」重复")
                    return@forEach
                }
                taken[key] = label
                rows += Row(room.id, room.grade, label, newCode, null)
                changes[room.id] = newCode
                grades[room.id] = null
            } else {
                val key = slotKey(targetGrade, label)
                val owner = taken[key]
                if (owner != null) {
                    rows += Row(room.id, room.grade, label, null, "与「$owner」重复")
                    return@forEach
                }
                taken[key] = label
                // 班号不变，只换年级 —— to 写成原班号，UI 用年级字段标出"→ 高二"
                rows += Row(room.id, room.grade, label, label, null)
                changes[room.id] = label
                grades[room.id] = targetGrade
            }
        }
        return Plan(rows, changes, grades, Direction.MOVE_GRADE)
    }

    /** 班名末尾的数字：「17班」→ 17、「1班」→ 1、「实验班」→ null。 */
    private fun trailingNumber(label: String): Int? {
        val core = label.removeSuffix("班").trim()
        val match = Regex("(\\d+)$").find(core) ?: return null
        return match.value.toIntOrNull()?.takeIf { it in 1..99 }
    }

    /**
     * 同一年级里「同一个班号」的占位键：编码 `2601` 和手写 `1班` 在同一级都算 1 班，
     * 不能当成两个不同的班放行。非数字的名字（`实验班`）按名字本身算。
     */
    private fun slotKey(grade: String, label: String): String {
        val parsed = GradeRules.parse(label)
        val no = parsed?.classNo ?: trailingNumber(label)
        return if (no != null) {
            "$grade|no:$no"
        } else {
            "$grade|name:${label.lowercase(Locale.US)}"
        }
    }
}
