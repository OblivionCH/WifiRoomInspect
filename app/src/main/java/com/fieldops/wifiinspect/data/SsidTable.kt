package com.fieldops.wifiinspect.data

/**
 * 「教室 ↔ SSID」对应表的粘贴解析（1.15.0）。纯函数，不碰磁盘、不弹 UI。
 *
 * 为什么要它：配网的 SSID 往往要到教室现场连上才拿得到，但学校手里其实有一张
 * **教室对应 SSID** 的表。与其 48 个班逐个点进去手动改，不如把表从 Excel 复制出来
 * 直接粘贴进来。所以每行的格式尽量宽松：
 *
 * ```
 * 2601 HYZ-2501
 * 2602 HYZ-2502 3楼
 * 高一2603, HYZ-2503, 3楼
 * ```
 *
 * - 分隔符认空格 / Tab / 逗号 / 分号 / 等号 / 冒号（中英文都认），多余列忽略
 * - 三列是 `班号 SSID 楼层/分组`，第三列可省；不写就不动原来的分组
 * - **Tab 分隔的行按列取**（1.21.0）：Excel 复制 / 文件导入 / 备份还原来的都是 Tab 分列，
 *   格子里的空格是值本身 —— 分组写成「1号楼 301」不会被空格拆成两列
 * - 班号列认：班级 id、班号编码（`2601`）、班号（`1` / `1班`）、`年级+班号`（`高一1` / `高一2601`）
 * - 空行、`#` / `//` 开头的行跳过（Excel 表头那行会落进「没匹配上」，不会被悄悄吞掉）
 *
 * 匹配不上的行、非法 SSID 单独列出来（带行号），不会让整张表失败；能匹配上的照常含在
 * 结果里，由界面在预览里给人确认后再写。
 */
object SsidTable {

    /** 解析出来的一条可用映射。 */
    data class Entry(
        val room: RoomInfo,
        val ssid: String,
        /** 第三列；null = 表里没写，不清动原分组。 */
        val group: String?,
        val line: Int
    )

    /** 没法用的一行（带原始行号和原文，预览里要让人能对上 Excel 的第几行）。 */
    data class Problem(val line: Int, val text: String, val reason: String)

    data class Plan(
        val entries: List<Entry>,
        val unmatched: List<Problem>,
        val invalid: List<Problem>,
        /** 同一个班出现了多次（取最后一行），列在这里提醒一句。 */
        val duplicates: List<String>
    ) {
        val hasWork: Boolean get() = entries.isNotEmpty()
    }

    fun plan(text: String, classes: List<RoomInfo>): Plan {
        val index = buildIndex(classes)
        val entries = ArrayList<Entry>()
        val unmatched = ArrayList<Problem>()
        val invalid = ArrayList<Problem>()
        val duplicates = LinkedHashSet<String>()

        text.lines().forEachIndexed { i, rawLine ->
            val lineNo = i + 1
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("//")) return@forEachIndexed

            val parts = if ('\t' in line) {
                // Tab 分列：按列号取，格子里的空格保留（「1号楼 301」是一个分组值）
                val cells = line.split('\t').map { it.trim() }
                cells.subList(0, cells.indexOfLast { it.isNotEmpty() } + 1)
            } else {
                line.split(SPLIT).map { it.trim() }.filter { it.isNotEmpty() }
            }
            if (parts.size < 2) {
                invalid += Problem(lineNo, line, "至少要有「班号 SSID」两列")
                return@forEachIndexed
            }
            val key = parts[0]
            val ssid = parts[1]
            val group = parts.getOrNull(2)?.let { RoomGroups.normalize(it) }
            SsidRules.validate(ssid)?.let { reason ->
                invalid += Problem(lineNo, line, reason)
                return@forEachIndexed
            }

            when (val matched = index[normalizeKey(key)]) {
                null -> unmatched += Problem(lineNo, line, "清单里找不到「$key」")
                else -> {
                    if (matched.size > 1) {
                        val names = matched.joinToString("、") { it.fullName }
                        invalid += Problem(lineNo, line, "「$key」能对上 ${matched.size} 个班（$names），请写完整班号")
                    } else {
                        val room = matched.first()
                        if (entries.any { it.room.id == room.id }) duplicates += room.fullName
                        entries.removeAll { it.room.id == room.id }
                        entries += Entry(room, SsidRules.normalize(ssid), group, lineNo)
                    }
                }
            }
        }
        return Plan(entries, unmatched, invalid, duplicates.toList())
    }

    /**
     * 一个班可能被好几种写法指到（`2601` / `2601班` / `高一2601` / `高一 1 班` / id）。
     * 把每种写法都建成索引；同一个班的多个写法归一后一样时只记一次，否则「2601班」
     * 这种一个班自己就占两个位置的键会被误判成"匹配到多个班"。
     */
    private fun buildIndex(classes: List<RoomInfo>): Map<String, List<RoomInfo>> {
        val map = LinkedHashMap<String, LinkedHashSet<RoomInfo>>()
        classes.forEach { room ->
            candidatesOf(room).forEach { key ->
                map.getOrPut(normalizeKey(key)) { LinkedHashSet() } += room
            }
        }
        return map.mapValues { it.value.toList() }
    }

    private fun candidatesOf(room: RoomInfo): List<String> {
        val label = room.label.trim()
        val display = room.labelDisplay
        val bare = label.removeSuffix("班")
        val list = ArrayList<String>(8)
        list += room.id
        list += label
        list += display
        list += bare
        if (!label.endsWith("班")) list += "${label}班"
        list += "${room.grade}$label"
        list += "${room.grade}$bare"
        list += "${room.grade}$display"
        return list
    }

    /** 去掉所有空白（含全角空格）再小写：Excel 里「高一 1 班」和「高一1班」要能对上。 */
    private fun normalizeKey(raw: String): String =
        raw.filterNot { it.isWhitespace() || it == '\u3000' }.lowercase()

    private val SPLIT = Regex("[\\s,，;；=＝:：]+")
}
