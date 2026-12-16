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
 * 年级清单落盘成 `grades`（1.12.0 起；1.13.0 统一成**有序的年级名表**）：
 * 建校模板只提供初始值，之后可以改名、在末尾新增年级、删掉任意年级（1.24.0 起）。
 * 表里的**顺序就是年级序号**（第 1 个 = 本学年入学的年级）—— `2601` 是哪一年级
 * 只看这个位置和当前学年，所以新增的年级同样按入学年自动升年级；
 * 「高一 1 班」和「2601」本来就是同一个班的两种写法（一个显示、一个编码）。
 * 默认不写这个字段时用模板的年级名表，所以 1.11.x 的文件照样能读。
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
     * [code] 是显示名（`2601` 或老的 `1班`）；[grade] 是**人工指定的年级**：
     * 手写班名（「实验班」这种）靠它定年级；删掉中间 / 前面的年级时，后面年级里靠编码
     * 推演的班也会把当前年级钉在这里（1.24.0）。其余编码班的这一栏是 null，每次现算。
     */
    private data class Entry(
        val seq: Int,
        val code: String,
        val id: String,
        val grade: String? = null,
        /**
         * 1.22.0：被删年级里的班先记「未分组」，同时记下原来那个年级名；
         * 以后再新建同名年级时按它自动归回原分组（见 [addGrade]）。
         */
        val orphanOf: String? = null
    )

    private data class Sheet(
        val template: SchoolTemplate,
        var nextSeq: Int,
        val entries: MutableList<Entry>,
        /** 有序的年级名表，顺序即年级序号；落盘在 `grades`，缺省用模板展开。 */
        val grades: MutableList<String>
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
        val names = sheet.grades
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
     * - `实验班` → 不是编码，班号原样存，年级钉在这个年级（[Entry.grade] = 传入的 grade）
     *
     * 判重按「同一年级 + 同班号」，不按全局：老清单里「1班」在高一高二各有一个，
     * 全局判重会把正常加班挡掉。
     */
    @Synchronized
    fun addClass(grade: String, label: String, today: LocalDate = LocalDate.now()): Added {
        val sheet = readSheet()
        if (grade !in sheet.grades) throw IOException("清单里没有「$grade」这个年级")
        val names = sheet.grades
        // 这个年级里只要有一个编码班号，就认为它已经迁移过了 —— 见 newEntryOf 的说明。
        // 空年级（班都被删光了）跟着全校走：全校都在用编码，它加第一个班就按编码来，
        // 否则空年级加出来的「1班」会钉死成人工年级、以后不再自动升年级
        val inGrade = sheet.entries.filter { effectiveGrade(it, today, names) == grade }
        val gradeIsCoded = inGrade.any { GradeRules.parse(it.code) != null } ||
            (inGrade.isEmpty() && sheet.entries.any { GradeRules.parse(it.code) != null })
        val (code, hint) = newEntryOf(label, grade, today, names, gradeIsCoded)

        // 手填的班号是编码时，它必须正好落在点的那个年级里：在「高二」填 2601
        // 会被算成高一 —— 当场拦住，否则班加完人找不到它（跑到别的分组去了）
        GradeRules.parse(code)?.let { parsed ->
            val slot = GradeRules.resolve(parsed, today, names)
            if (slot is GradeSlot.Named && slot.name != grade) {
                throw IOException("「$code」是「${slot.name}」的班号，不是「$grade」的")
            }
        }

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
     * 把一批班号 / 人工年级换掉（批量整理用），**id 一个都不动**。
     *
     * [changes] 是 id → 新班号；[grades] 是 id → 新的人工年级（可缺省 = 跟随编码推演）。
     * 1.20.0 起支持「编码 → 手写班名」：`changes` 给「1班」、`grades` 给推出来的年级，
     * 这样显示形式换了，年级归属留在原地，不会全班掉进「未分组」。
     * 也支持「只改年级、不改班号」（手写班批量移入另一个年级）。
     *
     * 返回实际改了几条。纯按 id 定位，找不到的静默跳过 —— 调用方给的是预览结果，
     * 中间要是有人删了班，不该整批失败。
     */
    @Synchronized
    fun applyCodes(
        changes: Map<String, String>,
        grades: Map<String, String?> = emptyMap(),
        today: LocalDate = LocalDate.now()
    ): List<RoomInfo> {
        if (changes.isEmpty() && grades.isEmpty()) return load(today)
        val sheet = readSheet()
        var touched = false
        sheet.entries.forEachIndexed { index, entry ->
            val hasGrade = grades.containsKey(entry.id)
            val newCode = changes[entry.id]?.trim()?.takeIf { it.isNotEmpty() }
            if (newCode == null && !hasGrade) return@forEachIndexed
            // 编码班号意味着"年级由编码决定"：没显式给人工年级时清掉旧提示，
            // 否则编码和人工值会一直打架，而且下次开年也不滚
            val grade = if (hasGrade) {
                grades[entry.id]?.trim()?.takeIf { it.isNotEmpty() }
            } else {
                null
            }
            val code = newCode ?: entry.code
            if (code == entry.code && grade == entry.grade) return@forEachIndexed
            sheet.entries[index] = entry.copy(code = code, grade = grade, orphanOf = null)
            touched = true
        }
        if (touched) writeSheet(sheet)
        return load(today)
    }

    // ------------------------------------------------------------------ 年级管理

    /**
     * 清单里的年级名表（按显示顺序），包含暂时没有班的。
     *
     * 界面拿它画分组标题 —— **不按"有班的年级"反推**：把某个年级的班删光之后
     * 它得留在原地（带一个「＋ 添加」），否则就再也加不回这个年级了。
     * 表里的顺序就是年级序号：第 1 个是本学年入学的年级，「高一 1 班」和
     * 「2601」就是这个年级里的同一个班（一个显示、一个编码）。
     */
    @Synchronized
    fun gradeDefs(): List<String> = readSheet().grades.toList()

    /**
     * 给一个年级改名。**只改显示名**，班级 id、截图、记录一个都不动；
     * 位置没变，所以编码班改完名照样按入学年自动升年级。
     * 人工指定的年级（[Entry.grade] 写着旧名的那些，比如迁移前的老班）跟着改成新名。
     */
    @Synchronized
    fun renameGrade(oldName: String, rawNew: String, today: LocalDate = LocalDate.now()): List<RoomInfo> {
        val sheet = readSheet()
        val index = sheet.grades.indexOf(oldName)
        if (index < 0) throw IOException("清单里没有「$oldName」这个年级")
        val normalized = GradeRules.normalizeGradeName(rawNew)
        if (normalized == oldName) return load(today)
        GradeRules.checkGradeName(rawNew, sheet.grades, self = oldName)?.let { throw IOException(it) }

        sheet.grades[index] = normalized
        sheet.entries.forEachIndexed { i, entry ->
            val gradeFix = if (entry.grade == oldName) normalized else entry.grade
            val orphanFix = if (entry.orphanOf == oldName) normalized else entry.orphanOf
            if (gradeFix != entry.grade || orphanFix != entry.orphanOf) {
                sheet.entries[i] = entry.copy(grade = gradeFix, orphanOf = orphanFix)
            }
        }
        writeSheet(sheet)
        return load(today)
    }

    /**
     * 在**最后**新增一个年级。
     *
     * 新增的年级和建校模板铺的那几个是同一种东西：位置就是年级序号，里面的班
     * 用班号编码（入学年 = 当前学年 - 这个位置），9 月 1 日一过自动升一级。
     * 只能加在最后 —— 插在中间会让后面所有年级的序号错位。
     *
     * **会改变已有班的年级时挡住**：加在最后意味着学制多了一年，原本「已毕业」
     * 的旧班（编码推出来超过学制的那些）会被算进新年级。学校加一个「职高部」
     * 时如果还留着三年前的旧班，就会看到"毕业生全变成职高部" —— 宁可报错让人先处理。
     */
    @Synchronized
    fun addGrade(rawName: String, today: LocalDate = LocalDate.now()): List<RoomInfo> {
        val sheet = readSheet()
        GradeRules.checkGradeName(rawName, sheet.grades)?.let { throw IOException(it) }
        val normalized = GradeRules.normalizeGradeName(rawName)
        val next = sheet.grades + normalized

        val moved = sheet.entries.filter { entry ->
            entry.grade == null &&
                effectiveGrade(entry, today, sheet.grades) != effectiveGrade(entry, today, next)
        }
        if (moved.isNotEmpty()) {
            val first = moved.first()
            val old = effectiveGrade(first, today, sheet.grades)
            throw IOException(
                "加「$normalized」会让 ${moved.size} 个「$old」的旧班（如 ${first.code}）算进新年级 —— " +
                    "年级是按入学年推的。先把这些旧班移除，再加年级"
            )
        }

        sheet.grades += normalized
        // 1.22.0：以前删掉同名年级时被放进「未分组」的班自动归回 —— 编码班按编码推演回去
        // （以后照样随学年自动滚），手写班名把人工资格改回这个年级；对不上的按原名钉住
        sheet.entries.forEachIndexed { index, entry ->
            if (entry.orphanOf == normalized) {
                val parsed = GradeRules.parse(entry.code)
                val slot = parsed?.let { GradeRules.resolve(it, today, sheet.grades) }
                val hint = if (slot is GradeSlot.Named && slot.name == normalized) null else normalized
                sheet.entries[index] = entry.copy(grade = hint, orphanOf = null)
            }
        }
        writeSheet(sheet)
        return load(today)
    }

    /**
     * 删除任意一个年级（1.22.0 起独立于「里面有没有班」；1.24.0 起不再限制只能删最后一个）。
     *
     * 规则和错误信息在 [GradeRules.gradeRemovalError]：不在年级表里 / 只剩一个年级不能删。
     *
     * - 被删年级里的班**不会被删**，统一记成「未分组」（[GradeRules.UNGROUPED_LABEL]，
     *   同时记下原年级名 `orphanOf`）。之后可以批量移入别的年级；如果再新建同名年级，
     *   [addGrade] 会按 `orphanOf` 把它们自动归回原分组（编码班继续按编码推演）。
     * - 删中间 / 前面的年级时，年级表位置变了：排在它后面的年级里靠编码推演的班
     *   （`grade` 为空的）把**当前年级钉进 `grade`**（人工年级），所以它们仍留在原年级，
     *   不会因为位置前移被算成别的年级或掉进「已毕业」；代价是这些班以后不再随学年自动滚。
     *   被删年级前面的年级位置没变，继续自动滚。
     */
    @Synchronized
    fun removeGrade(name: String, today: LocalDate = LocalDate.now()): List<RoomInfo> {
        val sheet = readSheet()
        GradeRules.gradeRemovalError(name, sheet.grades)?.let { throw IOException(it) }
        val index = sheet.grades.indexOf(name)
        val names = sheet.grades
        val nextNames = names.toMutableList().apply { removeAt(index) }
        sheet.entries.forEachIndexed { i, entry ->
            val before = effectiveGrade(entry, today, names)
            if (before == name) {
                sheet.entries[i] = entry.copy(
                    grade = GradeRules.UNGROUPED_LABEL,
                    orphanOf = name
                )
            } else if (entry.grade == null && effectiveGrade(entry, today, nextNames) != before) {
                // 删掉的是排在它前面的年级 → 编码推演的位置变了：把当前年级钉住
                sheet.entries[i] = entry.copy(grade = before)
            }
        }
        sheet.grades.removeAt(index)
        writeSheet(sheet)
        return load(today)
    }

    // ------------------------------------------------------------------ 内部

    /** 清单里所有条目（扁平），给迁移预览用。 */
    @Synchronized
    fun entries(): List<RoomInfo> = load()

    /** 年级名表，顺序即年级顺序（第 1 个 = 本学年入学的年级）。迁移预览靠它算入学年。 */
    @Synchronized
    fun gradeNames(): List<String> = readSheet().grades.toList()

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
        val template = SchoolTemplate.of(optText(root, "template").orEmpty())
        val grades = root.optJSONArray("grades")?.let { parseGrades(it) }
            ?.takeIf { it.isNotEmpty() }
            ?: defaultGrades(template)
        val entries = ArrayList<Entry>(array.length())
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val id = optText(item, "id") ?: continue
            val code = optText(item, "code") ?: id
            val grade = optText(item, "grade") ?: if (GradeRules.parse(code) == null) {
                // 手写班名丢了人工年级（老版本读坏的那批）：按建校 id 前缀救回来，救不回来归未分组
                inferGradeFromId(id, template, grades)
            } else {
                null
            }
            entries += Entry(
                seq = item.optInt("seq", i + 1),
                code = code,
                id = id,
                grade = grade,
                orphanOf = optText(item, "orphanOf")
            )
        }
        val maxSeq = entries.maxOfOrNull { it.seq } ?: 0
        val nextSeq = root.optInt("nextSeq", maxSeq + 1).coerceAtLeast(maxSeq + 1)
        return Sheet(template, nextSeq, entries, grades)
    }

    /**
     * 读一个可缺省的字符串字段（1.21.0）。
     *
     * 不能直接用 `JSONObject.optString`：**Android 自带的 org.json 在字段值是 JSON `null`
     * 的时候返回字面量字符串 `"null"`**（JVM 的 org.json 才返回 ""）。编码班在清单里的
     * `grade` 写的就是 JSON null，真机上读回来成了年级名 `"null"`，全部编码班挤进同一个
     * 「null」组 —— 1.20.0 一「转回手写班名」，2601 / 2501 / 2401 全被当成同一级里的
     * 1 班报「重复」，年级管理里高一二三又全是 0 个班。这里先 `has` + `isNull` 判空；
     * 顺手把已经被旧版本写成字符串 `"null"` 的老文件也当成没有。
     */
    private fun optText(obj: JSONObject, key: String): String? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val value = obj.optString(key).trim()
        if (value.isEmpty() || value == "null") return null
        return value
    }

    /**
     * 从班级 id 的前缀（建校 / v1 铺的 `G1-01`、`J2-03`、`P1-06`）反推年级，**只用于
     * 修复手写班名却丢了人工年级的记录**（1.21.0）。顺序对回 `sheet.grades` 的同位置。
     *
     * 认不出来（比如后来加的 `C-49`）就返回 null，照旧归「未分组」，不瞎猜。
     * 有正常人工年级或班号是可推演的编码时，根本不会走到这里。
     */
    private fun inferGradeFromId(id: String, template: SchoolTemplate, grades: List<String>): String? {
        val head = id.substringBefore("-").trim()
        if (head.isEmpty()) return null
        val index = SchoolRules.gradesOf(template).indexOfFirst {
            it.prefix.isNotEmpty() && head.equals(it.prefix, ignoreCase = true)
        }
        if (index < 0 || index >= grades.size) return null
        return grades[index]
    }

    /**
     * 读 `grades` 数组：新写法是年级名字符串 `["高一", "高二"]`。
     *
     * 也兼容 1.12.0 写过的对象写法 `[{"name":"高一","coded":true}]` —— `coded`
     * 字段已废弃（所有年级都按序号推年级），只取 `name`，旧文件不用手改。
     */
    private fun parseGrades(array: JSONArray): MutableList<String> {
        val grades = ArrayList<String>(array.length())
        for (i in 0 until array.length()) {
            val name = when (val raw = array.opt(i)) {
                is JSONObject -> raw.optString("name").trim()
                is String -> raw.trim()
                else -> ""
            }
            if (name.isEmpty() || name in grades) continue
            grades += name
        }
        return grades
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
            val name = optText(block, "name") ?: GradeRules.UNGROUPED_LABEL
            gradeNames += name
            val classArray = block.optJSONArray("classes")
            if (classArray == null) continue
            for (j in 0 until classArray.length()) {
                val item = classArray.optJSONObject(j) ?: continue
                val id = optText(item, "id") ?: continue
                entries += Entry(
                    seq = item.optInt("seq", j + 1),
                    code = optText(item, "label") ?: id,
                    id = id,
                    grade = name
                )
            }
        }
        val maxSeq = entries.maxOfOrNull { it.seq } ?: 0
        val grades = gradeNames.filter { it.isNotEmpty() }.distinct().toMutableList()
        return Sheet(SchoolRules.templateOf(gradeNames), maxSeq + 1, entries, grades)
    }

    private fun writeSheet(sheet: Sheet) {
        val array = JSONArray()
        sheet.entries.sortedBy { it.seq }.forEach { entry ->
            array.put(
                JSONObject().apply {
                    put("seq", entry.seq)
                    put("code", entry.code)
                    put("id", entry.id)
                    // 没有人工年级就不写这个字段（而不是写 JSON null）：读的一侧统一按「没有」
                    // 处理，1.21.0 起也避开 Android org.json 把 JSON null 读成 "null" 的坑
                    entry.grade?.let { put("grade", it) }
                    entry.orphanOf?.let { put("orphanOf", it) }
                }
            )
        }
        val gradeArray = JSONArray()
        sheet.grades.forEach { gradeArray.put(it) }
        val root = JSONObject().apply {
            put("version", VERSION)
            put("template", sheet.template.key)
            put("nextSeq", sheet.nextSeq)
            put("grades", gradeArray)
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
        entries = mutableListOf(Entry(1, "1班", "C1-01", "班级")),
        grades = defaultGrades(SchoolTemplate.BLANK)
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
                        }
                    )
                    seq += 1
                }
            }
            val gradeArray = JSONArray()
            defaultGrades(template).forEach { gradeArray.put(it) }
            val root = JSONObject().apply {
                put("version", VERSION)
                put("template", template.key)
                put("nextSeq", seq)
                put("grades", gradeArray)
                put("classes", array)
            }
            writeAtomically(file, root)
        }

        /** 模板展开成年级名表（初始值）。 */
        fun defaultGrades(template: SchoolTemplate): MutableList<String> =
            SchoolRules.gradeNamesOf(template).toMutableList()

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
