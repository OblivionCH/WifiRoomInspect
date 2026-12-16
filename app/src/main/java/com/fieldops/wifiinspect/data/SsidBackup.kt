package com.fieldops.wifiinspect.data

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 已存好的 WiFi 对应值导出备份（1.21.0）。纯函数，不碰磁盘。
 *
 * 导出一份 CSV（UTF-8 带 BOM，Excel / WPS 直接打开中文不乱码），每行三列：
 * `年级+班号, SSID, 楼层/分组`。第一列写成「高一2601」这种能唯一定位班级的写法 ——
 * 同一个 App 的「WiFi 对应表 → 粘贴导入 → 从文件导入」把这个文件原样选回来就能还原
 * （[SsidTable] 本来就认「年级+班号」写法，旧清单里高一高二都有「1班」时也不会对到多个班）。
 *
 * 开头几行以 `#` 开头是给人看的说明，导入时 [SsidTable] 会自动跳过。
 * 只导出**存过 SSID** 的班（没有 SSID 只有分组的不算「WiFi 对应值」；
 * 分组列随 SSID 一起导出、导入时一并还原）。
 */
object SsidBackup {

    private val DATE = DateTimeFormatter.ofPattern("yyyyMMdd", Locale.US)

    /** 导出成 CSV 文本（带 `#` 说明头；空行 / 无 SSID 的班不导出）。 */
    fun toCsv(
        classes: List<RoomInfo>,
        ssidMap: Map<String, String>,
        groupMap: Map<String, String>,
        today: LocalDate = LocalDate.now()
    ): String {
        val rows = classes.mapNotNull { room ->
            val ssid = ssidMap[room.id]?.trim().orEmpty()
            if (ssid.isEmpty()) return@mapNotNull null
            val group = groupMap[room.id]?.trim().orEmpty()
            listOf("${room.grade}${room.label}", ssid, group)
        }
        return buildString {
            append("# 班级巡检 WiFi 对应表备份（").append(today).append("）\n")
            append("# 共 ").append(rows.size).append(" 个班；每行：年级+班号, 本班 WiFi（SSID）, 楼层 / 分组\n")
            append("# 以 # 开头的行是说明；在 App 的「WiFi 对应表 → 粘贴导入 → 从文件导入」里选这个文件即可还原\n")
            rows.forEach { fields ->
                append(fields.joinToString(",") { escape(it) }).append('\n')
            }
        }
    }

    /** 落盘用的字节：UTF-8 + BOM（Excel 打开中文不乱码）。 */
    fun toBytes(
        classes: List<RoomInfo>,
        ssidMap: Map<String, String>,
        groupMap: Map<String, String>,
        today: LocalDate = LocalDate.now()
    ): ByteArray {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        return bom + toCsv(classes, ssidMap, groupMap, today).toByteArray(Charsets.UTF_8)
    }

    /** 备份文件名：`WiFi对应表备份-学校名-20261216.csv`（去掉文件名里不能用的字符）。 */
    fun suggestedFileName(schoolName: String, today: LocalDate = LocalDate.now()): String {
        val safe = schoolName.trim()
            .map { ch -> if (ch in "\\/:*?\"<>|\n\r\t") '_' else ch }
            .joinToString("")
            .take(24)
            .ifEmpty { "学校" }
        return "WiFi对应表备份-${safe}-${today.format(DATE)}.csv"
    }

    /** 标准 CSV 字段转义：含逗号 / 引号 / 换行时加引号，内部引号写两遍。 */
    private fun escape(field: String): String {
        val need = field.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        return if (!need) field else "\"" + field.replace("\"", "\"\"") + "\""
    }
}
