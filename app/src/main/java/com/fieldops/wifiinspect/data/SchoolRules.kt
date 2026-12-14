package com.fieldops.wifiinspect.data

import java.util.Locale

/**
 * 建校时选的班级模板。**只决定「第一次进去看到什么」**，之后增删班级不再受它约束
 * （用户随时可以在任意年级加/删班，模板不会回来改）。
 *
 * 为什么要有模板：这 App 原来只服务一所高中，进软件就该看到「高一 16 个班」。
 * 改成通用之后，让小学老师自己建 6 个年级 × 6 个班 = 36 次点击才能开始干活，
 * 这不符合"装上就能用"的目标。选一个学段，剩下的铺好。
 */
enum class SchoolTemplate(val key: String, val label: String, val hint: String) {
    SENIOR("senior", "高中", "高一 ~ 高三，各 16 个班"),
    JUNIOR("junior", "初中", "初一 ~ 初三，各 12 个班"),
    PRIMARY("primary", "小学", "一年级 ~ 六年级，各 6 个班"),
    BLANK("blank", "空白", "先建一个「1班」，年级自己定");

    companion object {
        /**
         * 按 key 找回模板。**认不出来时给 [SENIOR]**：JSON 被手工改坏、或者以后
         * 删掉某个模板，都不该让「添加学校」直接崩掉，给个最常用的默认值继续走。
         */
        fun of(key: String?): SchoolTemplate {
            val k = key?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.key == k } ?: SENIOR
        }
    }
}

/** 模板里一个年级要铺几个班。落盘由 [SchoolStore] 转成 classes.json。 */
data class GradePlan(val name: String, val prefix: String, val count: Int)

/**
 * 学校相关的纯规则：校名校验、编号分配、模板展开。
 *
 * **刻意不碰磁盘、不碰 `org.json`** —— 这三个都是最容易出错、最该有单元测试的地方，
 * 而 JVM 单元测试跑不到 `android.*` / `org.json`（见《单元测试指南》）。
 * 把它们挤在这里，[SchoolStore] 就只剩"读文件、写文件"这点没什么逻辑的活了。
 */
object SchoolRules {

    /** 学校名上限。学校全称一般 10 个字以内，24 字足够，也避免卡片标题换行到崩。 */
    const val MAX_NAME_LENGTH = 24

    /** 学校目录标识：`s1`、`s2`……ASCII、短、和班级 id（`G1-01`）不会撞。 */
    private val ID_PATTERN = Regex("^s(\\d{1,4})$")

    private val CONTROL_CHARS = Regex("[\\p{Cntrl}]")
    private val WHITESPACE_RUN = Regex("\\s+")

    private val PRIMARY_GRADE_NAMES =
        listOf("一年级", "二年级", "三年级", "四年级", "五年级", "六年级")

    /**
     * 校名规范化：去掉首尾空白，中间连续空白压成一个空格，全角空格也算空白。
     *
     * 为什么要压：同名判断是**字符串相等**，用户复制粘贴时多一个空格，
     * 界面上两张卡片看起来一模一样，实际是两所学校 —— 后面切错了都不知道为什么。
     */
    fun normalizeName(raw: String): String =
        raw.replace('\u3000', ' ').trim().replace(WHITESPACE_RUN, " ")

    /**
     * 判重用的"压缩名"：连空格一起去掉、再转小写。
     *
     * 「弘益高级中学」和「弘益 高级中学」只差一个空格 —— 在老师眼里是同一所学校，
     * 允许两所同时存在的结果就是两张几乎一样的卡片，切错了还以为是 App 抽风。
     * 英文校名的大小写差异同理。
     */
    fun compactName(raw: String): String =
        normalizeName(raw).replace(" ", "").lowercase(Locale.US)

    /**
     * 校名能不能用。能用返回 null，不能返回**给用户看的**原因。
     *
     * [existing] 传已有校名列表；[self] 传重命名时自己当前的名字，
     * 这样「改成和原来一样」不会被自己挡住。
     */
    fun checkName(raw: String, existing: Collection<String>, self: String? = null): String? {
        // 控制字符要在规范化**之前**挡：\n 会被"压成空格"吞掉，
        // 吞掉之后「第一\n中学」变成「第一 中学」就悄悄通过了 ——
        // 用户明明粘了一个多行的东西，却不知道为什么名字变了形
        if (CONTROL_CHARS.containsMatchIn(raw)) return "学校名里不能有换行或制表符"

        val name = normalizeName(raw)
        if (name.isEmpty()) return "请填学校名"
        if (name.length > MAX_NAME_LENGTH) return "学校名最多 $MAX_NAME_LENGTH 个字"

        val key = compactName(name)
        val selfKey = self?.let { compactName(it) }
        val clash = existing.any { compactName(it) == key && compactName(it) != selfKey }
        if (clash) return "已经有同名学校了，换个名字区分一下"
        return null
    }

    /**
     * 下一个可用的学校编号。
     *
     * **只增不减、绝不复用**：`s1` 被删掉之后，新学校拿到的是 `s2`。
     * 复用会让新学校继承 `s1` 目录里已经归档的截图和记录 ——
     * 这是"删了学校，新学校一进去全是别人的数据"这类事故的唯一来源。
     *
     * [taken] 要传**注册表里的 id + 磁盘上已有的目录名**：万一某次删学校时
     * 注册表写成功了但目录没挪走，那个目录也得算被占。
     */
    fun nextId(taken: Collection<String>): String {
        val max = taken.mapNotNull {
            ID_PATTERN.find(it.trim())?.groupValues?.get(1)?.toIntOrNull()
        }.maxOrNull() ?: 0
        return "s${max + 1}"
    }

    /** id 是不是本 App 认的格式。读注册表时用它挡掉手改出来的奇怪值。 */
    fun isValidId(id: String): Boolean = ID_PATTERN.matches(id.trim())

    /** 模板展开成年级清单。纯数据，落盘在 [SchoolStore]。 */
    fun gradesOf(template: SchoolTemplate): List<GradePlan> = when (template) {
        SchoolTemplate.SENIOR -> listOf(
            GradePlan("高一", "G1", 16),
            GradePlan("高二", "G2", 16),
            GradePlan("高三", "G3", 16)
        )

        SchoolTemplate.JUNIOR -> listOf(
            GradePlan("初一", "J1", 12),
            GradePlan("初二", "J2", 12),
            GradePlan("初三", "J3", 12)
        )

        SchoolTemplate.PRIMARY -> PRIMARY_GRADE_NAMES.mapIndexed { index, name ->
            GradePlan(name, "P${index + 1}", 6)
        }

        // 空白模板给一个年级、一个班：既不是空清单（空清单界面上没法加班，
        // 因为没有"年级"这一行可点），也不会假装知道用户学校长什么样
        SchoolTemplate.BLANK -> listOf(GradePlan("班级", "C1", 1))
    }

    /** 学段的年级名表，**顺序即年级顺序**（第 1 个就是入学那一年）。 */
    fun gradeNamesOf(template: SchoolTemplate): List<String> =
        gradesOf(template).map { it.name }

    /**
     * 从一批年级名反推学段。
     *
     * 只给 1.9.x 的老 `classes.json` 用 —— 那个格式里没存学段，只有年级名。
     * 反推不出来的（年级名千奇百怪，比如手改成「A 部」）落到 [SchoolTemplate.BLANK]，
     * 年级名表只剩一个「班级」，此时排序会把这些班归到最后一档，但**分组标题仍然用
     * 清单里原本的名字** —— 反推只影响顺序，不影响显示。
     */
    fun templateOf(gradeNames: Collection<String>): SchoolTemplate {
        val names = gradeNames.map { it.trim() }.filter { it.isNotEmpty() }
        return when {
            names.any { it.contains("高") } -> SchoolTemplate.SENIOR
            names.any { it.contains("初") } -> SchoolTemplate.JUNIOR
            names.any { it in PRIMARY_GRADE_NAMES || it.contains("年级") } -> SchoolTemplate.PRIMARY
            else -> SchoolTemplate.BLANK
        }
    }
}
