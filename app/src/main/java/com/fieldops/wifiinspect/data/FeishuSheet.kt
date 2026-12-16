package com.fieldops.wifiinspect.data

import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * 飞书字段类型。只列这一版用到的三种，`code` 就是开放平台的 `type` 数值。
 */
enum class FeishuFieldType(val code: Int, val label: String) {
    TEXT(1, "文本"),
    NUMBER(2, "数字"),
    DATE(5, "日期")
}

/** 固定列的定义。建列、缺列检查、写值三处共用这一份。 */
data class FeishuColumn(val name: String, val type: FeishuFieldType)

/**
 * 要写进飞书「某一周那一行」的**全部输入**。
 *
 * 单独做成一个数据类是给同步层用的：队列里只剩一个教学周号，
 * 而算一行需要「那一周的周一 + 班级清单 + 那一周的聚合记录 + 班级级 SSID」。
 * 把它打包起来，编排层就不必知道 `PeriodAggregator` / `RoomMetaStore` 怎么用。
 */
data class FeishuWeekInput(
    val weekNo: Int,
    val monday: LocalDate,
    val classes: List<RoomInfo>,
    val records: Map<String, RoomRecord>,
    val expectedSsids: Map<String, String> = emptyMap()
)

/**
 * 一整行「某一教学周」要写进飞书的东西。
 *
 * 为什么以**行**为单位而不是以格：一格变了，同一行那四个统计数也得跟着变，
 * 而格子是文本、飞书算不出来。所以 App 每次把整行重算一遍 ——
 * 48 个字符串拼接是纯内存操作，代价远小于"让飞书用公式猜文本里的状态"。
 */
data class FeishuRow(
    /** 教学周号，例如 15。 */
    val weekNo: Int,
    /** 这一行匹配用的主键文本，`第15周`。 */
    val title: String,
    /** 这一周的周一，`2026-12-07`。 */
    val mondayKey: String,
    /** 周一的 0 点时间戳，写「周起始日」这个日期字段用。 */
    val mondayMs: Long,
    /** `12-07 ~ 12-13`。 */
    val rangeText: String,
    val counts: Counts,
    /** 本周异常明细，一段文本。 */
    val detail: String,
    /** 每个班一格，顺序与班级清单一致。 */
    val cells: List<Cell>,
    val syncedAtMs: Long
) {

    /**
     * 四个统计数。
     *
     * 注意它们**不是互斥的四份**，别拿去做「加起来等于应测班数」的校验：
     * - [done] 按「有没有归档截图」算，`网络差` / `串网` 的班也算完成了
     * - [abnormal] 只看网络侧（连不上 / 串网 / 网络差），和 [done] 会重叠
     * - [notTested] 只算「一个测速记录都没有」的（未测 + 只归档未测）
     *
     * 做成互斥反而会失真：一个班既完成了又网络差，两个数都该 +1。
     */
    data class Counts(
        val expected: Int = 0,
        val done: Int = 0,
        val abnormal: Int = 0,
        val noSignal: Int = 0,
        val notTested: Int = 0
    )

    /** 一格。保留 [classId] 是为了排错时能对回是哪个班，不只是给人看的文本。 */
    data class Cell(val column: String, val classId: String, val text: String)

    /** 单元格文本非空的格数。用来在设置页说「48 格里有 43 格有字」。 */
    val filledCells: Int get() = cells.count { it.text.isNotEmpty() }

    /**
     * 列名 → 值。值类型必须和 [FeishuColumn.type] 对得上：
     * 文本给 String，数字给 Int，日期给 Long（毫秒时间戳）。
     *
     * 这里用**列名**做 key 而不是 `field_id`：`field_id` 是网络层的事
     * （见 [FeishuClient]），逻辑层不该知道它。
     */
    fun fields(): Map<String, Any?> {
        val map = LinkedHashMap<String, Any?>(FeishuSheet.FIXED_COLUMNS.size + cells.size)
        map[FeishuSheet.COL_WEEK] = title
        map[FeishuSheet.COL_WEEK_START] = mondayMs
        map[FeishuSheet.COL_RANGE] = rangeText
        map[FeishuSheet.COL_EXPECTED] = counts.expected
        map[FeishuSheet.COL_DONE] = counts.done
        map[FeishuSheet.COL_ABNORMAL] = counts.abnormal
        map[FeishuSheet.COL_NO_SIGNAL] = counts.noSignal
        map[FeishuSheet.COL_NOT_TESTED] = counts.notTested
        map[FeishuSheet.COL_DETAIL] = detail
        map[FeishuSheet.COL_SYNCED_AT] = syncedAtMs
        cells.forEach { map[it.column] = it.text }
        return map
    }

    /**
     * 预建「还没到的那一周」时只写身份信息。
     *
     * 为什么不写统计数：第 18 周还没到，把「未测数 48」写进去，表上一眼看过去
     * 像是"这周一个班都没测"——而它只是还没发生。空白才如实。
     */
    fun initFields(): Map<String, Any?> = linkedMapOf(
        FeishuSheet.COL_WEEK to title,
        FeishuSheet.COL_WEEK_START to mondayMs,
        FeishuSheet.COL_RANGE to rangeText,
        FeishuSheet.COL_EXPECTED to counts.expected
    )
}

/**
 * 「一周 × 一班」这张矩阵表里，App 该写什么。
 *
 * 这个文件是飞书对接里**唯一值得单测的东西**：它决定了学校在表里看到的每一个字。
 * 判定规则一律转手给 [RoomVerdicts] —— 界面、状态图、飞书三处必须同一个答案，
 * 否则现场就会看到"手机上红、表里绿"，那种错误没人会怀疑到代码上。
 */
object FeishuSheet {

    // ---------------------------------------------------------------- 固定列

    /** 行主键。**同时是这一行在表里的身份**：`第15周`。 */
    const val COL_WEEK = "教学周"
    const val COL_WEEK_START = "周起始日"
    const val COL_RANGE = "日期范围"
    const val COL_EXPECTED = "应测班数"
    const val COL_DONE = "完成数"
    const val COL_ABNORMAL = "异常数"
    const val COL_NO_SIGNAL = "无信号数"
    const val COL_NOT_TESTED = "未测数"
    const val COL_DETAIL = "本周异常明细"
    const val COL_SYNCED_AT = "同步时间"

    /**
     * 左侧固定列的**顺序**。建表时按这个顺序建，缺列检查也按这个顺序报，
     * 用户照着飞书界面从左往右对，不会看串行。
     */
    val FIXED_COLUMNS: List<FeishuColumn> = listOf(
        FeishuColumn(COL_WEEK, FeishuFieldType.TEXT),
        FeishuColumn(COL_WEEK_START, FeishuFieldType.DATE),
        FeishuColumn(COL_RANGE, FeishuFieldType.TEXT),
        FeishuColumn(COL_EXPECTED, FeishuFieldType.NUMBER),
        FeishuColumn(COL_DONE, FeishuFieldType.NUMBER),
        FeishuColumn(COL_ABNORMAL, FeishuFieldType.NUMBER),
        FeishuColumn(COL_NO_SIGNAL, FeishuFieldType.NUMBER),
        FeishuColumn(COL_NOT_TESTED, FeishuFieldType.NUMBER),
        FeishuColumn(COL_DETAIL, FeishuFieldType.TEXT),
        FeishuColumn(COL_SYNCED_AT, FeishuFieldType.DATE)
    )

    /** 固定列名集合，班列命名时要避开。 */
    private val FIXED_NAMES: Set<String> = FIXED_COLUMNS.map { it.name }.toSet()

    // ---------------------------------------------------------------- 行

    /** `第15周`。行的身份，改一个字就会多出一行，所以别在这里加日期。 */
    fun weekTitle(weekNo: Int): String = "第${weekNo}周"

    /** `12-07 ~ 12-13`。 */
    fun rangeText(monday: LocalDate): String {
        val sunday = monday.plusDays(6)
        return "${monday.monthValue.toString().padStart(2, '0')}-" +
            "${monday.dayOfMonth.toString().padStart(2, '0')} ~ " +
            "${sunday.monthValue.toString().padStart(2, '0')}-" +
            sunday.dayOfMonth.toString().padStart(2, '0')
    }

    /** 某天 0 点的时间戳。飞书的日期字段收毫秒时间戳，不做时区换算就写不进去。 */
    fun startOfDayMs(date: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Long =
        date.atStartOfDay(zone).toInstant().toEpochMilli()

    /** 从打包好的输入组装一整行。同步层走这个入口。 */
    fun buildRow(input: FeishuWeekInput, syncedAtMs: Long = System.currentTimeMillis()): FeishuRow =
        buildRow(
            weekNo = input.weekNo,
            monday = input.monday,
            classes = input.classes,
            records = input.records,
            expectedSsids = input.expectedSsids,
            syncedAtMs = syncedAtMs
        )

    /**
     * 预建还没到的那一周。只填身份和应测班数，格子留白。
     */
    fun initRow(weekNo: Int, monday: LocalDate, expectedCount: Int): FeishuRow = FeishuRow(
        weekNo = weekNo,
        title = weekTitle(weekNo),
        mondayKey = monday.toString(),
        mondayMs = startOfDayMs(monday),
        rangeText = rangeText(monday),
        counts = FeishuRow.Counts(expected = expectedCount),
        detail = "",
        cells = emptyList(),
        syncedAtMs = 0L
    )

    /**
     * 组装一整行。
     *
     * [records] 是「本周聚合」的结果（`manifest.rooms`），[expectedSsids] 是班级级
     * 登记的应连 WiFi。**两个都传 null 也算正常**：一周刚开始时没人是错。
     */
    fun buildRow(
        weekNo: Int,
        monday: LocalDate,
        classes: List<RoomInfo>,
        records: Map<String, RoomRecord>,
        expectedSsids: Map<String, String> = emptyMap(),
        syncedAtMs: Long = System.currentTimeMillis()
    ): FeishuRow {
        val names = columnNames(classes)
        val cells = ArrayList<FeishuRow.Cell>(classes.size)
        val problems = ArrayList<String>(8)
        var done = 0
        var abnormal = 0
        var noSignal = 0
        var notTested = 0

        classes.forEach { room ->
            val record = records[room.id]
            val expectedSsid = expectedSsids[room.id]
            val verdict = verdictOf(record, expectedSsid)
            val column = names[room.id] ?: room.id

            when (verdict) {
                RoomVerdict.OK -> Unit
                RoomVerdict.NO_SIGNAL -> {
                    noSignal++
                    problems += "$column 无信号"
                }
                RoomVerdict.OFFLINE -> {
                    abnormal++
                    problems += "$column 连不上"
                }
                RoomVerdict.SSID_MISMATCH -> {
                    abnormal++
                    problems += "$column 串网"
                }
                RoomVerdict.SLOW -> {
                    abnormal++
                    val detail = slowDetail(record?.net)
                    problems += if (detail.isEmpty()) "$column 网络差" else "$column 网络差$detail"
                }
                RoomVerdict.TESTED_ONLY -> problems += "$column 未归档"
                RoomVerdict.ARCHIVED_ONLY -> {
                    notTested++
                    problems += "$column 只归档未测"
                }
                RoomVerdict.NOT_TESTED -> notTested++
            }
            if (record?.done == true) done++

            cells += FeishuRow.Cell(
                column = column,
                classId = room.id,
                text = cellText(verdict, record, expectedSsid)
            )
        }

        return FeishuRow(
            weekNo = weekNo,
            title = weekTitle(weekNo),
            mondayKey = monday.toString(),
            mondayMs = startOfDayMs(monday),
            rangeText = rangeText(monday),
            counts = FeishuRow.Counts(
                expected = classes.size,
                done = done,
                abnormal = abnormal,
                noSignal = noSignal,
                notTested = notTested
            ),
            detail = detailText(problems),
            cells = cells,
            syncedAtMs = syncedAtMs
        )
    }

    /**
     * 算一个班的结论。
     *
     * 和界面唯一的区别是第三个参数：界面传**当前**连着的 WiFi（实时），
     * 这里传**记录里存下的** SSID（当时的）。
     *
     * 为什么不能共用一个：翻历史周、或者昨晚归档的班今晚才同步，这时候去读系统
     * WiFi 状态，读到的是"现在连着谁"，拿去判上周有没有串网只会得出错误结论。
     * 1.11.0 起 `NetSnapshot.ssid` 存了当时那个值，才有了可复现的判断。
     */
    fun verdictOf(record: RoomRecord?, expectedSsid: String?): RoomVerdict =
        RoomVerdicts.of(record, expectedSsid, record?.net?.ssid)

    // ---------------------------------------------------------------- 格内文本

    /** 一格最多这么长。飞书列宽按字符估的，超了就折行，48 行看着像一堵墙。 */
    private const val MAX_CELL_LEN = 60

    /**
     * 格子里那一行字。
     *
     * 「未测」故意留**空字符串**：空格子一眼就能看出漏，写「未测」反而像一种结果。
     * 其余几种都带 emoji —— 文本格没有底色，颜色只能靠它。
     */
    fun cellText(
        verdict: RoomVerdict,
        record: RoomRecord?,
        expectedSsid: String? = null
    ): String {
        val text = when (verdict) {
            RoomVerdict.NOT_TESTED -> return ""
            RoomVerdict.NO_SIGNAL,
            RoomVerdict.ARCHIVED_ONLY,
            RoomVerdict.TESTED_ONLY -> "${verdict.emoji} ${verdict.label}"

            RoomVerdict.OFFLINE ->
                "${verdict.emoji} ${verdict.label}${ssidSuffix(record, expectedSsid)}"

            RoomVerdict.SSID_MISMATCH ->
                "${verdict.emoji} ${verdict.label}${mismatchSuffix(record, expectedSsid)}"

            RoomVerdict.SLOW -> {
                val detail = slowDetail(record?.net)
                val head = if (detail.isEmpty()) {
                    "${verdict.emoji} ${verdict.label}"
                } else {
                    "${verdict.emoji} ${verdict.label} $detail"
                }
                head + ssidSuffix(record, expectedSsid)
            }

            RoomVerdict.OK ->
                "${verdict.emoji} ${verdict.label}${ssidSuffix(record, expectedSsid)}"
        }
        return if (text.length <= MAX_CELL_LEN) text else text.take(MAX_CELL_LEN - 1) + "…"
    }

    /** ` · HYZ-2501`；没有 SSID 就整段省略 —— 别留一个孤零零的分隔符。 */
    private fun ssidSuffix(record: RoomRecord?, expectedSsid: String?): String {
        val ssid = record?.net?.ssid?.trim().orEmpty()
            .ifEmpty { expectedSsid?.trim().orEmpty() }
        return if (ssid.isEmpty()) "" else " · $ssid"
    }

    /**
     * ` · 实测HYZ-2503≠HYZ-2501`。
     *
     * 把两个名字都写出来：只写「串网」的话，人得点进飞书才敢确定是不是真串了；
     * 两个名字摆在一起，看一眼就知道是"手滑连错了"还是"这班根本不该有网"。
     */
    private fun mismatchSuffix(record: RoomRecord?, expectedSsid: String?): String {
        val expected = expectedSsid?.trim().orEmpty()
        val actual = record?.net?.ssid?.trim().orEmpty()
        return when {
            actual.isNotEmpty() && expected.isNotEmpty() -> " · 实测$actual≠$expected"
            actual.isNotEmpty() -> " · 实测$actual"
            expected.isNotEmpty() -> " · 应为$expected"
            else -> ""
        }
    }

    /**
     * 「网络差」后面跟的那个数。
     *
     * 只报**越线的那一项**：延时 520ms 就写 `520ms`，不要同时甩 `520ms/0.3Mbps`
     * 上去 —— 一格就那么大，两个数字挤在一起谁都不看。
     */
    fun slowDetail(net: NetSnapshot?): String {
        if (net == null) return ""
        val latency = net.latencyMs
        if (latency != null && latency > NetProbeResult.LATENCY_LIMIT_MS) return "${latency}ms"
        val down = net.downMbps
        if (down != null && down < NetProbeResult.DOWNLOAD_LIMIT_MBPS) {
            return String.format(Locale.US, "%.1fMbps", down)
        }
        // 两项都达标却被判成不正常（判定规则换过、或数据是手工改的）：
        // 给一个实际数字，比让"网络差"三个字悬在那里强
        latency?.let { return "${it}ms" }
        down?.let { return String.format(Locale.US, "%.1fMbps", it) }
        return ""
    }

    // ---------------------------------------------------------------- 列名

    private const val MAX_COLUMN_LEN = 100

    /**
     * 每个班一列，列名默认用班号（`2501` 这类编码）或「年级 + 班名」（`高三 17 班`）。
     *
     * 为什么手写班名要带年级：编码 `2501` 本身已经说明是哪个年级，但老数据的
     * `17班` 只说班号 —— 高三新加的 17 班如果列名只写 `17班`，表里就看不出
     * 是哪个年级，也和旁边「高三 1 班」的写法对不上。
     *
     * 为什么要一套 fallback：班号是**用户自己填的**，老数据里全是「1班」，三个年级
     * 各有一个 —— 直接拿去建列，飞书会因为重名整个失败（而且报错在第二个列上，
     * 前面已经建好的列得手工删）。
     *
     * 三级退化：`2501` / `高三 17 班` → `高三 17 班` → `1班(高一)` → `1班(高一)2`。
     * 返回 id → 列名，顺序和传入的 [classes] 一致。
     */
    fun columnNames(classes: List<RoomInfo>): Map<String, String> {
        val base = classes.associate { it.id to baseNameOf(it) }
        val baseCount = base.values.groupingBy { it }.eachCount()
        val used = FIXED_NAMES.toMutableSet()
        val result = LinkedHashMap<String, String>(classes.size)

        classes.forEach { room ->
            val b = base.getValue(room.id)
            val full = fullNameOf(room)
            val withGrade = "$b(${room.grade})"
            val candidates = buildList {
                // 重名的班号一个都不用：否则先出现的那个独占 `1班`，
                // 后两个变成 `高一 1 班`、`高二 1 班`，表格里一眼看过去像三种东西
                if (baseCount.getValue(b) <= 1) add(preferredNameOf(room))
                add(full)
                add(withGrade)
                for (i in 2..9) add("$withGrade$i")
            }
            val chosen = candidates.asSequence()
                .map { clampColumn(it) }
                .firstOrNull { it.isNotEmpty() && it !in used }
                ?: clampColumn(room.id)
            used += chosen
            result[room.id] = chosen
        }
        return result
    }

    /** 列名兜底的最内层：`label` 为空就用 id（id 是 ASCII 的，永远有）。 */
    private fun baseNameOf(room: RoomInfo): String = room.label.trim().ifEmpty { room.id }

    /**
     * 班号唯一时的首选列名：编码 `2501` 直接用；手写班名（`17班` / `实验班`）
     * 补成「高三 17 班」—— 手写班名本身分不出年级，直接当列名在表里看不出是哪个年级。
     */
    private fun preferredNameOf(room: RoomInfo): String {
        val label = room.label.trim()
        if (label.isEmpty()) return room.id
        if (GradeRules.parse(label) != null) return label
        return room.fullName.trim().ifEmpty { room.id }
    }

    private fun fullNameOf(room: RoomInfo): String =
        room.fullName.trim().ifEmpty { room.id }

    private fun clampColumn(name: String): String {
        // 换行、制表符会把飞书表头撑成两行，其他都保留（中文班号、括号都没问题）
        val clean = name.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ').trim()
        return if (clean.length <= MAX_COLUMN_LEN) clean else clean.take(MAX_COLUMN_LEN)
    }

    // ---------------------------------------------------------------- 明细

    /** 明细列最多列这么多个班，再多只报总数。 */
    private const val MAX_DETAIL_ITEMS = 12

    /** 明细列的字数上限。飞书文本字段能存更多，但一条读不完的明细等于没有。 */
    private const val MAX_DETAIL_LEN = 180

    fun detailText(problems: List<String>): String {
        if (problems.isEmpty()) return ""
        val shown = problems.take(MAX_DETAIL_ITEMS)
        var text = shown.joinToString("；")
        if (problems.size > shown.size) text += "；…共 ${problems.size} 个"
        if (text.length <= MAX_DETAIL_LEN) return text
        // 按分隔符截，别把一个班号砍成两半；截完补回分隔符，
        // 否则「…跳过去…」会让最后一个班看起来像是写完了
        val cut = text.lastIndexOf('；', MAX_DETAIL_LEN - 2)
        return if (cut > 0) {
            text.substring(0, cut) + "；…"
        } else {
            text.take(MAX_DETAIL_LEN) + "…"
        }
    }
}
