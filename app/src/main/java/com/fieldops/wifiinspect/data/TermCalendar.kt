package com.fieldops.wifiinspect.data

import com.fieldops.wifiinspect.util.WeekUtil
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * 教学周锚点：**某一个周一（[mondayKey]）是第 [week] 教学周**。
 *
 * 为什么不直接存「开学日期」：开学日期只是锚点的一种**输入方式**，不是唯一方式。
 * 学校算"第 3 周"的时候，自然周可能已经过了 4 周（比如开学第一周只上了两天），
 * 这时候说"这周是第 3 周"比改开学日期直观得多。两种输入最终都归到同一条记录，
 * 语义只有一句：**以最近一次设置为准**。
 *
 * 为什么对齐到周一：同一个自然周内每天必须显示同一个周号，否则日历上"这行是第几周"
 * 就答不出来了。见 [TermWeek.weekNoOf]。
 */
data class TermAnchor(
    val mondayKey: String,
    val week: Int,
    /**
     * 用户直接输入的开学日期，**可能不是周一**。
     *
     * 单存一个周一是不够的：学校 9 月 1 日（周二）开学，锚点周一算出来是 8 月 31 日，
     * 界面上回显「开学 08-31」，用户会以为自己设错了。所以把原始输入也留下来。
     * 用"当前是第几周"校正时没有这个输入，为空 —— 那时按锚点倒推的周一就是开学周。
     */
    val enteredStartKey: String = ""
) {

    /** 界面上的开学日期：优先用用户输入的那天，否则按锚点倒推的周一。 */
    val startKey: String
        get() = enteredStartKey.ifEmpty {
            runCatching {
                LocalDate.parse(mondayKey, DATE)
                    .minusWeeks((week - 1).toLong())
                    .format(DATE)
            }.getOrDefault(mondayKey)
        }

    /** 界面上只露 `09-01`，年份在这一行里没有信息量。 */
    val startLabel: String get() = startKey.takeLast(5)

    companion object {
        val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US)
    }
}

/**
 * 教学周号的计算。**纯函数，不碰磁盘** —— 存储是 [TermCalendar] 的事。
 *
 * 所有日期运算都委托 [WeekUtil]，别在这里另写一套"哪天是周一"。
 */
object TermWeek {

    /** 按"开学日期"建锚点：那天所在的周一算第 1 周，那天本身也记下来用于回显。 */
    fun anchorFromTermStart(start: LocalDate): TermAnchor =
        TermAnchor(
            mondayKey = WeekUtil.mondayOf(start).format(TermAnchor.DATE),
            week = 1,
            enteredStartKey = start.format(TermAnchor.DATE)
        )

    /** 按"今天是第几周"建锚点：今天所在的周一算第 [week] 周。 */
    fun anchorFromCurrentWeek(week: Int, today: LocalDate): TermAnchor =
        TermAnchor(WeekUtil.mondayOf(today).format(TermAnchor.DATE), week.coerceIn(1, 60))

    /**
     * 这一天是第几教学周。锚点为空（还没设置）或这一天在开学前，返回 null。
     *
     * 两侧都先对齐到周一再算差值，所以 `days` 必然是 7 的整数倍；不是的话说明
     * 锚点里存了个不是周一的值（手工改过文件），此时干脆返回 null 而不是给个偏一位的数。
     */
    fun weekNoOf(anchor: TermAnchor?, date: LocalDate): Int? {
        if (anchor == null) return null
        val anchorMonday = runCatching {
            LocalDate.parse(anchor.mondayKey, TermAnchor.DATE)
        }.getOrNull() ?: return null
        val days = ChronoUnit.DAYS.between(anchorMonday, WeekUtil.mondayOf(date))
        if (days % 7 != 0L) return null
        val no = anchor.week + (days / 7).toInt()
        return no.takeIf { it >= 1 }
    }

    /**
     * 反查：第 [weekNo] 教学周的周一。是 [weekNoOf] 的逆运算。
     *
     * 飞书同步要用它 —— 队列里存的只有教学周号（`15`），而写进表里的是
     * 「周起始日」这个日期字段。翻到历史周、或者隔了好几天才补同步时，
     * 都必须能从周号还原出那一周的周一，不能拿"今天所在的周"顶替。
     *
     * 周号早于锚点（开学前）也照样算得出来，返回的是开学之前的某一天 ——
     * 这比返回 null 好：那种数据本来就说明周号是错的，让它显形，别静静丢掉。
     */
    fun mondayOf(anchor: TermAnchor?, weekNo: Int): LocalDate? {
        if (anchor == null) return null
        val anchorMonday = runCatching {
            LocalDate.parse(anchor.mondayKey, TermAnchor.DATE)
        }.getOrNull() ?: return null
        return anchorMonday.plusWeeks((weekNo - anchor.week).toLong())
    }
}

/**
 * 教学周锚点的落盘。
 *
 * 放 `files/schools/s1/inspection/term.json`，和这所学校的巡检数据同一个目录 ——
 * 它本身就是"这份数据属于哪个学期"的元信息，备份或排查时一起看最方便。
 * （1.9.0 起按学校分目录：两所学校的开学日期不一样，共用一份必然有一边是错的。）
 *
 * 只存一条锚点，不存学期表：学校每个学期开头重设一次就行，比维护一份学期列表
 * 少一个必须保持正确的数据结构。
 */
class TermCalendar(private val inspectionDir: File) {

    private val file: File get() = File(inspectionDir, FILE_NAME)

    @Synchronized
    fun load(): TermAnchor? {
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return null
        return runCatching {
            val root = JSONObject(text)
            val monday = root.optString("anchorMonday").trim()
            val week = root.optInt("anchorWeek", 0)
            if (monday.isEmpty() || week < 1) {
                null
            } else {
                TermAnchor(monday, week, root.optString("termStart").trim())
            }
        }.getOrNull()
    }

    @Synchronized
    fun save(anchor: TermAnchor) {
        val root = JSONObject().apply {
            put("schemaVersion", SCHEMA_VERSION)
            put("anchorMonday", anchor.mondayKey)
            put("anchorWeek", anchor.week)
            put("termStart", anchor.enteredStartKey)
            put("updatedAt", System.currentTimeMillis())
        }
        val target = file
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "$FILE_NAME.tmp")
        tmp.writeText(root.toString(2), Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(root.toString(2), Charsets.UTF_8)
            tmp.delete()
        }
    }

    @Synchronized
    fun clear() {
        runCatching { file.delete() }
    }

    companion object {
        const val SCHEMA_VERSION = 1
        private const val FILE_NAME = "term.json"
    }
}
