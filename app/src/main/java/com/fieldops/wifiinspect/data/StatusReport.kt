package com.fieldops.wifiinspect.data

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 班级列表状态图：文件名和"还差哪几个班"的文字。
 *
 * 为什么单独拎出来：这张图是**发到微信群里给学校看的**，它承载的信息
 * 和界面上不一样（要能脱离 App 独立成立），所以"图里写什么"需要能单独测。
 * 而渲染本身（Compose 离屏出图）在 JVM 上测不了 —— 见《单元测试指南》。
 */
object StatusReport {

    /** 状态图的 MIME。微信只认具体类型，给 `image/png` 比 `*\/​*` 可靠。 */
    const val MIME = "image/png"

    /**
     * 状态图文件名：`弘益高级中学_第15周_状态_2026-12-12.png`。
     *
     * 和导出的 zip 共用一套命名习惯（校名 → 周次 → 内容 → 日期），
     * 这样在同一个下载/相册目录里，同一周的那张图和那个 zip 会挨在一起。
     *
     * [termWeekNo] 为 null（没设教学周）就不带那一段 —— **不要填个假的周号**，
     * 学校看到「第0周」会以为算错了。
     */
    fun fileName(schoolName: String, termWeekNo: Int?, dateKey: String): String {
        val school = FileNames.part(schoolName) ?: "学校"
        val week = termWeekNo?.takeIf { it >= 1 }?.let { "第${it}周_" } ?: ""
        return "${school}_${week}状态_${dateKey}.png"
    }

    /**
     * 还没完成的班级，按年级/班序排好。
     *
     * 用 [RoomInfo.fullName]（「高一 1 班」）而不是班号：「1 班」在三个年级里都有，
     * 群里只写一串「1 班 5 班」等于没说。
     */
    fun undone(classes: List<RoomInfo>, doneIds: Set<String>): List<RoomInfo> =
        classes.filterNot { it.id in doneIds }

    /**
     * 一句话说清"还差哪几个"。
     *
     * 全部完成时给 [allDoneText] —— 这张图的重点从"差谁"变成"齐了"，
     * 是两种完全不同的结论，不能用同一个句式。
     */
    fun undoneText(
        undone: List<RoomInfo>,
        allDoneText: String = "全部完成"
    ): String {
        if (undone.isEmpty()) return allDoneText
        // 太多就不全列：48 个班一个都没测时，列 48 个名字会把图变成一堵墙，
        // "未完成 48 个"本身已经是完整信息
        val shown = undone.take(MAX_LISTED)
        val names = shown.joinToString("、") { it.fullName }
        return if (undone.size > MAX_LISTED) {
            "未完成 ${undone.size} 个：$names 等"
        } else {
            "未完成 ${undone.size} 个：$names"
        }
    }

    /** 生成时间戳，落在图最底下。`2026-12-14 11:20`。 */
    fun stamp(epochMs: Long): String = Instant.ofEpochMilli(epochMs)
        .atZone(ZoneId.systemDefault())
        .format(STAMP)

    /** 最多列几个班名。再多就只报总数。 */
    private const val MAX_LISTED = 8

    private val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US)
}
