package com.fieldops.wifiinspect.data

import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * 年级 / 班级清单的读写。**一所学校一份**，文件路径由调用方给（[SchoolStore.classesFileOf]）。
 *
 * 结构从 1.10.0 起改成**扁平**的（v2）：
 * ```json
 * { "version": 2, "template": "senior", "nextSeq": 49,
 *   "classes": [ { "seq": 1, "code": "2601", "id": "G1-01" } ] }
 * ```
 *
 * 为什么不按年级分块了：年级是 [GradeRules] 从班号里算出来的，存下来就会过期 ——
 * 9 月一到，清单里写着「高一」的那批班还是高一。扁平之后年级只是**渲染时的分组**，
 * 每年自动滚，一个数字都不用改。
 *
 * 三条不变的老规矩：
 * - `id` 是永久键（图片文件名、manifest 的键都指着它），**加了班、改了班号都不动它**。
 * - `id` 只增不减，删掉的号不复用，免得新班继承旧班的截图。
 * - `code` 只是显示名（班号），用户想改就改，不影响任何历史数据。
 *
 * **老文件（v1，按年级分块）照样能读**：把块名塞进 `gradeHint`，行为跟升级前一模一样。
 * 只有真正写入时才会落成 v2 —— 也就是说"没动过清单的学校"一直停在 v1，
 * 想转成班号编码得走 [ClassMigration]（带预览）。
 */
class ClassRepository(private val file: File) {

    /** 加完一个班的结果：新清单 + 刚加的那个（界面要拿它显示全名）。 */
    data class Added(val classes: List<RoomInfo>, val room: RoomInfo)

    /**
     * 清单里的一条。
     *
     * [code] 是显示名（`2601` 或老的 `1班`）；[grade] 是**人工指定的年级**，
     * 只在班号不是编码写法时才非空（「实验班」这种）。编码班号这一栏永远是 null，
     * 年级每次打开都现算。
     */
    private data class Entry(
        val seq: Int,
        val code: String,
        val id: String,
        val grade: String? = null
    )

    private data class Sheet(
        val template: SchoolTemplate,
        var nextSeq: Int,
        val entries: MutableList<Entry>
    )

    // ------------------------------------------------------------------ 读

    /**
     * 展平成按年级、班号顺序排好的列表。
     *
     * **顺序就是界面上分组的顺序**：界面拿 `map { it.grade }.distinct()` 分组，
     * 所以这里必须保证同年级连续、年级之间按学制顺序。毕业的、编码在未来的
     * 排在所有年级之后。
     *
     * 组内仍按班号里的数字排，不按 [Entry.seq]（`seq` 只增不减，
     * 删掉 5 班再加一个「5班」会拿到 seq=17，按 seq 排它会跑到最后一行）。
     */
    @Synchronized
    fun load(today: LocalDate = LocalDate.now()): List<RoomInfo> {
        val sheet = readSheet()
        val names = SchoolRules.gradeNamesOf(sheet.template)
        return sheet.entries
            .map { it to effectiveGrade(it, today, names) }
            .sortedWith(
                compareBy(
                    { gradeRank(it.second, names) },
                    { ClassOrder.keyOf(it.first.code).first },
                    { ClassOrder.keyOf(it.first.code).second },
                    { it.first.code },
                    { it.first.seq }
                )
            )
            .map { RoomInfo(grade = it.second, label = it.first.code, id = it.first.id) }
    }

    // ------------------------------------------------------------------ 写

    /**
     * 往指定年级加一个班，返回最新清单和这个班。
     *
     * [label] 的三种写法都认：
     * - `2601` / `202601` → 已经是班号编码，规范化成 `2601` 直接用
     * - `17` → 补成「这个年级当前的入学年 + 17」，即高二是 `2517`
     * - `实验班` → 不是编码，落到人工年级（[Entry.grade] = 传入的 grade）
     *
     * 判重按「同一年级 + 同班号」，不按全局：老清单里「1班」在高一高二各有一个，
     * 全局判重会把正常加班挡掉。
     */
    @Synchronized
    fun addClass(grade: String, label: String, today: LocalDate = LocalDate.now()): Added {
        val sheet = readSheet()
        val names = SchoolRules.gradeNamesOf(sheet.template)
        // 这个年级里只要有一个编码班号，就认为它已经迁移过了 —— 见 newEntryOf 的说明
        val gradeIsCoded = sheet.entries.any {
            effectiveGrade(it, today, names) == grade && GradeRules.parse(it.code) != null
        }
        val (code, hint) = newEntryOf(label, grade, today, names, gradeIsCoded)

        val clash = sheet.entries.any {
            it.code.trim().equals(code, ignoreCase = true) &&
                effectiveGrade(it, today, names) == grade
        }
        if (clash) throw IOException("「$grade $code」已经在清单里了")

        val seq = sheet.nextSeq
        val id = String.format(Locale.US, "C-%02d", seq)
        sheet.entries += Entry(seq = seq, code = code, id = id, grade = hint)
        sheet.nextSeq = seq + 1
        writeSheet(sheet)

        val room = RoomInfo(grade = grade, label = code, id = id)
        return Added(load(today), room)
    }

    /**
     * 从清单里移除一个班。
     * 只改清单，**不删**已经归档的截图和清单记录 —— 数据比列表重要，
     * 误删了还能从磁盘找回来。
     */
    @Synchronized
    fun removeClass(id: String, today: LocalDate = LocalDate.now()): List<RoomInfo> {
        val sheet = readSheet()
        if (sheet.entries.removeAll { it.id == id }) writeSheet(sheet)
        return load(today)
    }

    /**
     * 把一批班号的编码换掉（迁移用），**id 一个都不动**。
     *
     * 返回实际改了几条。纯按 id 定位，找不到的静默跳过 —— 调用方给的是预览结果，
     * 中间要是有人删了班，不该整批失败。
     */
    @Synchronized
    fun applyCodes(changes: Map<String, String>, today: LocalDate = LocalDate.now()): List<RoomInfo> {
        if (changes.isEmpty()) return load(today)
        val sheet = readSheet()
        var touched = false
        sheet.entries.forEachIndexed { index, entry ->
            val newCode = changes[entry.id]?.trim()?.takeIf { it.isNotEmpty() } ?: return@forEachIndexed
            if (newCode == entry.code) return@forEachIndexed
            // 换成编码班号就意味着"年级由编码决定"，人工年级要清掉，
            // 否则编码和人工值会一直打架，而且下次开年也不滚
            sheet.entries[index] = entry.copy(code = newCode, grade = null)
            touched = true
        }
        if (touched) writeSheet(sheet)
        return load(today)
    }

    // ------------------------------------------------------------------ 内部

    /** 清单里所有条目（扁平），给迁移预览用。 */
    @Synchronized
    fun entries(): List<RoomInfo> = load()

    /** 学段的年级名表。顺序即年级顺序，迁移时靠它算"高一 = 本学年入学"。 */
    @Synchronized
    fun gradeNames(): List<String> = SchoolRules.gradeNamesOf(readSheet().template)

    private fun effectiveGrade(entry: Entry, today: LocalDate, names: List<String>): String =
        GradeRules.gradeLabelOf(entry.code, entry.grade, today, names)

    /**
     * 排序用的年级档位。乘 10 是为了留出空档，以后要在年级之间插一档（比如「预科」）
     * 不用回头改所有比较。
     */
    private fun gradeRank(grade: String, names: List<String>): Int {
        val index = names.indexOf(grade)
        if (index >= 0) return index * 10
        return when (grade) {
            GradeRules.GRADUATED_LABEL -> (names.size) * 10
            GradeRules.NOT_STARTED_LABEL -> (names.size + 1) * 10
            else -> (names.size + 2) * 10
        }
    }

    /**
     * 把用户填的班名翻译成「落盘的班号 + 要不要带人工年级」。
     *
     * 纯函数（不碰磁盘），但和 [Entry] 绑得紧，就放在这里而不另开文件。
     *
     * [gradeIsCoded] 决定「17」「17班」这种只填序号时补成什么：
     * - 这个年级**已经迁移过**（里面有编码班号）→ 补成 `2617`
     * - 还没迁移 → 保持 `17班`，跟旁边的格子一个样子
     *
     * 这条规则的意义是让迁移成为"一个年级一个年级地发生"：用户在别处点了
     * 一次转换，之后新加的班自然跟上，不会出现「2601 2602 17班」这种混排。
     */
    private fun newEntryOf(
        label: String,
        grade: String,
        today: LocalDate,
        names: List<String>,
        gradeIsCoded: Boolean
    ): Pair<String, String?> {
        val raw = label.trim()
        if (raw.isEmpty()) throw IOException("请填班号")

        // 已经是编码：统一成 4 位写法，202601 和 2601 存下来得是同一个
        GradeRules.parse(raw)?.let { return it.text to null }

        // 只填了班内序号（带不带「班」字都认）
        val no = raw.removeSuffix("班").trim().toIntOrNull()
        if (no != null && no in 1..99) {
            val gradeIndex = names.indexOf(grade)
            if (gradeIndex >= 0 && gradeIsCoded) {
                val enrollYear = GradeRules.academicYearOf(today) - gradeIndex
                return GradeRules.format(enrollYear, no) to null
            }
            return "${no}班" to grade
        }

        // 不是编码（「实验班」「国际部A班」）：班号原样存，年级钉死在这个年级
        return raw to grade
    }

    private fun readSheet(): Sheet {
        val f = file
        if (!f.exists()) {
            val seeded = fallbackSheet()
            writeSheet(seeded)
            return seeded
        }
        val text = runCatching { f.readText(Charsets.UTF_8) }.getOrNull()
            ?: return fallbackSheet()
        // 解析失败**不落盘**：文件坏了还能找人把 JSON 抠出来，
        // 拿默认结构覆盖一遍就真没了
        return parse(text) ?: fallbackSheet()
    }

    private fun parse(text: String): Sheet? = runCatching {
        val root = JSONObject(text)
        val flat = root.optJSONArray("classes")
        if (flat != null) {
            flatSheet(root, flat)
        } else {
            val legacy = root.optJSONArray("grades")
            if (legacy != null) legacySheet(legacy) else null
        }
    }.getOrNull()

    /** v2：扁平清单。 */
    private fun flatSheet(root: JSONObject, array: JSONArray): Sheet {
        val template = SchoolTemplate.of(root.optString("template"))
        val entries = ArrayList<Entry>(array.length())
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val id = item.optString("id").trim()
            if (id.isEmpty()) continue
            entries += Entry(
                seq = item.optInt("seq", i + 1),
                code = item.optString("code").trim().ifEmpty { id },
                id = id,
                grade = item.optString("grade").trim().ifEmpty { null }
            )
        }
        val maxSeq = entries.maxOfOrNull { it.seq } ?: 0
        val nextSeq = root.optInt("nextSeq", maxSeq + 1).coerceAtLeast(maxSeq + 1)
        return Sheet(template, nextSeq, entries)
    }

    /**
     * v1：按年级分块。块名当人工年级，班名当班号 —— 读出来之后行为和升级前一致
     * （年级不随学年滚动，因为它是人存的值），要滚动得走迁移。
     */
    private fun legacySheet(array: JSONArray): Sheet {
        val entries = ArrayList<Entry>()
        val gradeNames = ArrayList<String>()
        for (i in 0 until array.length()) {
            val block = array.optJSONObject(i) ?: continue
            val name = block.optString("name").trim().ifEmpty { GradeRules.UNGROUPED_LABEL }
            gradeNames += name
            val classArray = block.optJSONArray("classes")
            if (classArray == null) continue
            for (j in 0 until classArray.length()) {
                val item = classArray.optJSONObject(j) ?: continue
                val id = item.optString("id").trim()
                if (id.isEmpty()) continue
                entries += Entry(
                    seq = item.optInt("seq", j + 1),
                    code = item.optString("label").trim().ifEmpty { id },
                    id = id,
                    grade = name
                )
            }
        }
        val maxSeq = entries.maxOfOrNull { it.seq } ?: 0
        return Sheet(SchoolRules.templateOf(gradeNames), maxSeq + 1, entries)
    }

    private fun writeSheet(sheet: Sheet) {
        val array = JSONArray()
        sheet.entries.sortedBy { it.seq }.forEach { entry ->
            array.put(
                JSONObject().apply {
                    put("seq", entry.seq)
                    put("code", entry.code)
                    put("id", entry.id)
                    put("grade", entry.grade ?: JSONObject.NULL)
                }
            )
        }
        val root = JSONObject().apply {
            put("version", VERSION)
            put("template", sheet.template.key)
            put("nextSeq", sheet.nextSeq)
            put("classes", array)
        }
        writeAtomically(file, root)
    }

    /**
     * 文件不存在 / 读坏时的兜底：一个年级、一个班。
     *
     * 1.9.0 之前这里铺的是「高一/高二/高三 各 16 个班」，因为 App 只服务一所高中。
     * 现在学段由建校时选的模板决定（[SchoolTemplate]），走到这个兜底说明
     * **建校流程没写成功**（理论上不会发生），此时铺 48 个班的假数据只会让人困惑
     * —— 「这学校怎么凭空多出三个年级」。给最小可用结构，让用户自己加。
     */
    private fun fallbackSheet(): Sheet = Sheet(
        template = SchoolTemplate.BLANK,
        nextSeq = 2,
        entries = mutableListOf(Entry(1, "1班", "C1-01", "班级"))
    )

    companion object {
        private const val VERSION = 2

        /**
         * 按模板铺一份**带班号编码**的初始清单（1.10.0 起新建学校走这条路）。
         *
         * 入学年按年级倒推：高一是本学年入学的（26 级），高二是上一级（25 级）。
         * 这样建完校直接就是「2601… 2501… 2401…」，第二年 9 月自动整体上移一格。
         */
        fun seed(file: File, template: SchoolTemplate, today: LocalDate = LocalDate.now()) {
            val academicYear = GradeRules.academicYearOf(today)
            val array = JSONArray()
            var seq = 1
            SchoolRules.gradesOf(template).forEachIndexed { gradeIndex, plan ->
                val enrollYear = academicYear - gradeIndex
                for (no in 1..plan.count) {
                    array.put(
                        JSONObject().apply {
                            put("seq", seq)
                            put("code", GradeRules.format(enrollYear, no))
                            put("id", String.format(Locale.US, "%s-%02d", plan.prefix, no))
                            put("grade", JSONObject.NULL)
                        }
                    )
                    seq += 1
                }
            }
            val root = JSONObject().apply {
                put("version", VERSION)
                put("template", template.key)
                put("nextSeq", seq)
                put("classes", array)
            }
            writeAtomically(file, root)
        }

        private fun writeAtomically(target: File, root: JSONObject) {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeText(root.toString(2), Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                target.writeText(root.toString(2), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }
}

/**
 * 班级在列表里的显示顺序。
 *
 * 按**班名里的数字**排，不按 `seq` —— `seq` 只增不减，删掉 5 班再加一个「5班」
 * 拿到的是 seq=17，按 seq 排它会跑到最后一行末尾，用户看到的是
 * 「1 2 3 4 6 7 … 16 5」。而 `seq` / `id` 不复用是故意的：id 一旦复用，
 * 新班就会继承旧班已经归档的截图。
 *
 * 单独抽出来是为了能直接写单元测试 —— 排序规则是纯函数，不该藏在
 * 需要 Context 的 ClassRepository 里面。
 */
internal object ClassOrder {

    /** 班名末尾的连续数字，「高一17班」→ 17。 */
    private val TRAILING_DIGITS = Regex("(\\d+)$")

    /**
     * 排序键：(是否非数字, 班号)。
     *
     * 「17班」→ (0, 17)；「实验班」→ (1, 0)，排在所有数字班之后。
     * 只看末尾的数字，所以「高一17班」这种写法也能排对；
     * 班号编码 `2601` 也是数字，天然按大小排。
     */
    fun keyOf(label: String): Pair<Int, Int> {
        val core = label.removeSuffix("班").trim()
        val digits = TRAILING_DIGITS.find(core)?.value?.toIntOrNull()
        return if (digits != null) 0 to digits else 1 to 0
    }

    /** 排序比较器，和 [ClassRepository.load] 里用的是同一份规则。 */
    fun comparator(): Comparator<String> =
        compareBy({ keyOf(it).first }, { keyOf(it).second }, { it })
}
