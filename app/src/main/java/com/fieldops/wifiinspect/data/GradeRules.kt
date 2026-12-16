package com.fieldops.wifiinspect.data

import java.time.LocalDate
import java.util.Locale

/**
 * 班号编码：`2501` = **2025 年入学**的 1 班。
 *
 * 为什么要有编码：年级（高一/高二/高三）是从入学年推出来的，不是存下来的。
 * 存年级的话 9 月 1 日一过，「高一」还挂在高一的格子上，得人工改 48 个班；
 * 编码之后每年自动滚，改一个数字都不用。
 *
 * 前两位是年份、后两位是班内序号。年份取后两位（`25`）而不是全写（`2025`），
 * 是现场贴门牌的习惯；[GradeRules.parse] 两种都认，`202501` 一样能解析。
 */
data class ClassCode(val enrollYear: Int, val classNo: Int) {

    /** 落盘和显示用的写法：`2501`。 */
    val text: String get() = String.format(Locale.US, "%02d%02d", enrollYear % 100, classNo)
}

/**
 * 编码解析出来的"这个班现在该是几年级"。
 *
 * 四种情况都得能表达：正常、已毕业（编码合法但超出学制）、还没入学（编码在未来）、
 * 以及"这压根不是编码班号"（「实验班」这种，得靠人工指定的年级兜底）。
 */
sealed interface GradeSlot {
    /** 编码能算出年级，且落在学制范围内。 */
    data class Named(val index: Int, val name: String) : GradeSlot

    /** 算出来超过学制的最后一年 —— 这个班已经毕业了，数据要留着，但不该混进在册名单。 */
    data object Graduated : GradeSlot

    /** 算出来是 0 或负数 —— 编码填的是未来的年份，八成是打错了。 */
    data object NotStarted : GradeSlot

    /** 不是「年份+序号」的写法，没法推算。 */
    data object NotCoded : GradeSlot
}

/**
 * 班号编码与年级推演的**全部规则**。纯函数，不碰磁盘、不碰 `org.json`。
 *
 * 单独成一个文件是为了能直接跑 JVM 单元测试 —— 学年边界这种东西错一天，
 * 全校 48 个班就集体错一个年级，比任何 UI bug 都难发现。
 */
object GradeRules {

    /**
     * 学年从 **9 月 1 日** 起算。
     *
     * 用月份而不是"开学那天"：各校开学日差几天，但 9 月 1 日是学年的行政边界。
     * 7、8 月属于**上一学年**（暑假），所以 7 月打开 App，2025 级的班还是高一 ——
     * 这跟老师嘴里的说法一致，也跟成绩单上的学年一致。
     */
    const val SCHOOL_YEAR_START_MONTH = 9

    /** 已毕业的班在界面上归到这个分组，排在所有年级之后。 */
    const val GRADUATED_LABEL = "已毕业"

    /** 编码在未来（或打错）时的分组名。 */
    const val NOT_STARTED_LABEL = "未入学"

    /** 既没编码、也没指定年级 —— 只可能出现在手改坏了的清单里。 */
    const val UNGROUPED_LABEL = "未分组"

    /** 年级名上限。够写「高三年级（国际部）」，又不会把年级标题挤成两行。 */
    const val MAX_GRADE_NAME_LENGTH = 12

    /** 系统分组名，用户不能拿来当年级名（不然「已毕业」会和真年级撞在一起）。 */
    private val RESERVED_GRADE_NAMES = setOf(GRADUATED_LABEL, NOT_STARTED_LABEL, UNGROUPED_LABEL)

    private val CONTROL_CHARS = Regex("[\\p{Cntrl}]")
    private val WHITESPACE_RUN = Regex("\\s+")

    /**
     * 年级能不能删（1.22.0 起独立成一条**只判顺序**的规则，不再和「里面有没有班」混在一起）。
     * 能删返回 null，不能删返回**给用户看的**原因。
     *
     * 年级表里的位置就是年级序号（第 1 个 = 本学年入学）：
     * - 只能删排在最后的那个 —— 删中间或前面的会让后面所有年级的序号整体前移，
     *   比如删掉空的高二，原本高三的 2401 会被算成高二；
     * - 至少要留一个年级（删光了年级表就空了）。
     *
     * 里面**有班也能删**：那些班不会被删，删除时统一记为「未分组」（见
     * [ClassRepository.removeGrade]），之后再批量移入别的年级；如果又新建同名年级，
     * 它们会自动归回原分组。
     *
     * 界面（年级管理的「删除年级」独立页）和 [ClassRepository.removeGrade] 共用这一条规则。
     */
    fun gradeRemovalError(name: String, defs: List<String>): String? {
        if (name !in defs) return "清单里没有「$name」这个年级"
        if (defs.size <= 1) return "至少要留一个年级，最后一个年级不能删"
        if (defs.lastOrNull() != name) {
            return "只能从最后一个年级开始删 —— 删中间或前面的会让后面年级的班号序号整体错位" +
                "（要删「$name」，得先删掉排在它后面的年级）"
        }
        return null
    }

    /**
     * 年级名规范化：全角空格当空格、连续空白压成一个、去首尾。
     *
     * 和校名同一套理由：年级名判重是字符串相等，粘进来多一个空格，
     * 界面上两条标题看起来一模一样，实际是「两个年级」。
     */
    fun normalizeGradeName(raw: String): String =
        raw.replace('\u3000', ' ').trim().replace(WHITESPACE_RUN, " ")

    /**
     * 年级名能不能用。能用返回 null，不能返回**给用户看的**原因。
     *
     * [existing] 传清单里已有的年级名；[self] 传改名前的名字 —— 改成自己
     * （或者只改了空格）不算撞名。
     */
    fun checkGradeName(raw: String, existing: Collection<String>, self: String? = null): String? {
        // 控制字符要在规范化之前挡：\n 会被"压成空格"吞掉，吞掉之后
        // 「高一\n」就悄悄变成了合法的「高一」
        if (CONTROL_CHARS.containsMatchIn(raw)) return "年级名里不能有换行或制表符"

        val name = normalizeGradeName(raw)
        if (name.isEmpty()) return "请填年级名"
        if (name.length > MAX_GRADE_NAME_LENGTH) return "年级名最多 $MAX_GRADE_NAME_LENGTH 个字"
        if (name in RESERVED_GRADE_NAMES) return "「$name」是系统分组用的名字，换一个"

        val selfName = self?.let { normalizeGradeName(it) }
        val clash = existing.any {
            val other = normalizeGradeName(it)
            other == name && other != selfName
        }
        if (clash) return "已经有「$name」这个年级了"
        return null
    }

    private val DIGITS = Regex("^\\d+$")

    /**
     * 解析班号。认不出来返回 null（调用方转去用人工年级）。
     *
     * 只认两种长度，不做模糊匹配：
     * - 4 位 `2501` → 2025 年入学、1 班
     * - 6 位 `202501` → 同上
     *
     * 3 位、5 位一律当"不是编码"，因为 3 位没法判断哪两位是年份。
     */
    fun parse(raw: String?): ClassCode? {
        val code = raw?.trim().orEmpty()
        if (code.length != 4 && code.length != 6) return null
        if (!DIGITS.matches(code)) return null

        val enrollYear = when (code.length) {
            4 -> 2000 + code.substring(0, 2).toInt()
            else -> code.substring(0, 4).toInt()
        }
        val classNo = code.substring(code.length - 2).toInt()

        // 年份和班号都要落在"真有人这么编"的范围里：1899 年入学的班不存在，
        // 0 班也不存在。宁可判成"不是编码"，让它走人工年级，也不要算出负数年级
        if (enrollYear !in 1990..2099) return null
        if (classNo < 1) return null
        return ClassCode(enrollYear, classNo)
    }

    /** 反方向：给定入学年和班号，拼出 `2501`。 */
    fun format(enrollYear: Int, classNo: Int): String =
        ClassCode(enrollYear, classNo).text

    /**
     * 这一天属于哪个**学年**。2026 年 12 月 → 2026；2026 年 8 月 → 2025。
     */
    fun academicYearOf(date: LocalDate): Int =
        if (date.monthValue >= SCHOOL_YEAR_START_MONTH) date.year else date.year - 1

    /**
     * 这个班在 [date] 那天是几年级。[gradeNames] 是学段的年级名表
     * （高中 `[高一, 高二, 高三]`，小学 6 个）。
     *
     * 序号 1 = 表里的第一个年级。算出来超过表的长度就是毕业了。
     */
    fun resolve(code: ClassCode, date: LocalDate, gradeNames: List<String>): GradeSlot {
        val index = academicYearOf(date) - code.enrollYear + 1
        return when {
            index < 1 -> GradeSlot.NotStarted
            index > gradeNames.size -> GradeSlot.Graduated
            else -> GradeSlot.Named(index, gradeNames[index - 1])
        }
    }

    /**
     * 一个班现在该归到哪个年级分组。
     *
     * [gradeHint]（清单里人工指定的年级）优先于编码 —— 「实验班」这种没有编码的班
     * 只能靠它；编码班号在迁移完之后 [gradeHint] 是空的，就走推演。
     *
     * 返回的一定是非空字符串：分组的键不能是空串，否则界面上会出现一个没有标题的区块。
     */
    fun gradeLabelOf(
        code: String,
        gradeHint: String?,
        date: LocalDate,
        gradeNames: List<String>
    ): String {
        val hint = gradeHint?.trim().orEmpty()
        if (hint.isNotEmpty()) return hint

        val parsed = parse(code) ?: return UNGROUPED_LABEL
        return when (val slot = resolve(parsed, date, gradeNames)) {
            is GradeSlot.Named -> slot.name
            GradeSlot.Graduated -> GRADUATED_LABEL
            GradeSlot.NotStarted -> NOT_STARTED_LABEL
            GradeSlot.NotCoded -> UNGROUPED_LABEL
        }
    }
}
