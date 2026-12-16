package com.fieldops.wifiinspect.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.zip.ZipInputStream

/**
 * 「粘贴导入」的文件版（1.21.0）：把 **Excel（.xlsx）/ CSV / TSV** 文件读成 [SsidTable]
 * 吃得下的文本（每行一条、制表符分隔）。纯函数、只用 JDK 的 zip / 字符集，JVM 单测覆盖。
 *
 * 现场的表大多原本就是 Excel，让人再从 Excel 里复制出来粘贴，多一步就多一批贴错格式的。
 * 所以直接选文件：
 * - `.xlsx`：解开 zip，读 `xl/sharedStrings.xml` + 第一个工作表 `xl/worksheets/sheet1.xml`，
 *   按单元格的列号还原成「行 → 各列」；
 * - `.csv` / `.tsv` / 文本：先按引号规则切成单元格（`"A,B"` 不拆开、`""` 还原成 `"`），
 *   再用制表符拼回去 —— 后面统一交给 [SsidTable.plan] 识别「班号  SSID  [分组]」；
 * - 中文 Excel 导出的 CSV 常常是 **GBK** 编码，UTF-8 解不开时回退 GBK；
 * - 老式二进制 `.xls` 读不了，明确提示在 Excel / WPS 里「另存为」`.xlsx` 或 `.csv`。
 *
 * 只是「换一种方式拿到同样的文本」，匹配 / 校验 / 去重规则仍然只有 [SsidTable] 一份。
 */
object SsidImport {

    /** 读文件的结果：成功给 [text]，失败给 [error]（都可直接显示给人看）。 */
    data class Loaded(val text: String? = null, val error: String? = null)

    /** 文件大小上限：对应表顶多几十行，超过这个数多半是选错了文件（也防解压炸弹）。 */
    const val MAX_BYTES = 4 * 1024 * 1024

    private const val MAX_XML_BYTES = 8 * 1024 * 1024

    private val ZIP_MAGIC = byteArrayOf(0x50, 0x4B, 0x03, 0x04)
    private val XLS_MAGIC = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte())

    /** 从文件字节读：按内容（魔数）和扩展名判断是 xlsx、老 xls 还是文本。 */
    fun fromBytes(bytes: ByteArray, fileName: String? = null): Loaded {
        if (bytes.isEmpty()) return Loaded(error = "文件是空的")
        if (bytes.size > MAX_BYTES) {
            return Loaded(error = "文件太大（最多 ${MAX_BYTES / 1024 / 1024} MB），对应表一般只有几十行")
        }
        if (startsWith(bytes, XLS_MAGIC)) {
            return Loaded(
                error = "这是老式 .xls 文件，App 读不了；请在 Excel / WPS 里「另存为」.xlsx 或 .csv 再导入"
            )
        }
        val name = fileName.orEmpty()
        if (startsWith(bytes, ZIP_MAGIC) || name.endsWith(".xlsx", ignoreCase = true)) {
            return parseXlsx(bytes)
        }
        return runCatching {
            Loaded(text = parseDelimited(decodeText(bytes)))
        }.getOrElse { Loaded(error = "读不出这个文件：${it.message ?: "格式不认识"}") }
    }

    /**
     * 字节 → 文本：先按 UTF-8 解（严格模式，带 BOM 也认）；解不开再按 GBK
     * （中文 Excel 导出的 CSV 常见 GBK）；都不行就按 UTF-8 宽松兜底，不在这里报错。
     */
    fun decodeText(bytes: ByteArray): String {
        val start = if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()
        ) 3 else 0
        val slice = ByteBuffer.wrap(bytes, start, bytes.size - start)
        val utf8 = runCatching {
            StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(slice.duplicate())
                .toString()
        }.getOrNull()
        if (utf8 != null) return utf8
        val gbk = runCatching {
            Charset.forName("GBK").newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .decode(slice.duplicate())
                .toString()
        }.getOrNull()
        return gbk ?: String(bytes, start, bytes.size - start, StandardCharsets.UTF_8)
    }

    /**
     * CSV / TSV / 粘贴文本 → 规范化的「制表符分隔」文本：
     * - 引号里的逗号 / 制表符 / 换行不拆（`"HYZ,1"` 是一格），`""` 还原成一个引号；
     * - 逗号、制表符、分号、全角逗号都当列分隔（和 [SsidTable] 的宽松口径一致）；
     * - 空行丢掉；`#` / `//` 开头的注释行原样保留（[SsidTable] 自己会跳过）。
     */
    fun parseDelimited(text: String): String {
        val out = StringBuilder()
        var i = 0
        val n = text.length
        while (i < n) {
            val cells = ArrayList<String>()
            val cell = StringBuilder()
            var inQuotes = false
            var ended = false
            while (i < n && !ended) {
                val c = text[i]
                if (inQuotes) {
                    if (c == '"') {
                        if (i + 1 < n && text[i + 1] == '"') {
                            cell.append('"')
                            i += 2
                        } else {
                            inQuotes = false
                            i++
                        }
                    } else {
                        cell.append(c)
                        i++
                    }
                } else {
                    when (c) {
                        '"' -> {
                            inQuotes = true
                            i++
                        }
                        '\r' -> {
                            i++
                            if (i < n && text[i] == '\n') i++
                            ended = true
                        }
                        '\n' -> {
                            i++
                            ended = true
                        }
                        ',', '\t', ';', '，' -> {
                            cells += cell.toString().trim()
                            cell.setLength(0)
                            i++
                        }
                        else -> {
                            cell.append(c)
                            i++
                        }
                    }
                }
            }
            cells += cell.toString().trim()
            while (cells.isNotEmpty() && cells.last().isEmpty()) cells.removeAt(cells.size - 1)
            if (cells.isEmpty()) {
                // 空行（比如单独的换行）
            } else {
                val first = cells.first()
                val comment = first.startsWith("#") || first.startsWith("//")
                if (comment || cells.any { it.isNotEmpty() }) {
                    out.append(cells.joinToString("\t")).append('\n')
                }
            }
        }
        return out.toString().trimEnd('\n')
    }

    // ------------------------------------------------------------------ xlsx

    /**
     * 读 `.xlsx` 的第一个工作表。
     *
     * 只认标准 OOXML 结构：`xl/sharedStrings.xml`（共享字符串表）+ `xl/worksheets/sheet1.xml`
     * （没有 sheet1 就取文件名最小的那个工作表）。单元格三种取值都认：
     * `t="s"` 查共享字符串、`t="inlineStr"` 内联文本、其余当数字 / 文本直接取 `<v>`。
     */
    private fun parseXlsx(bytes: ByteArray): Loaded {
        val wanted = LinkedHashMap<String, ByteArray>()
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                var total = 0
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name ?: continue
                    val pick = name == "xl/sharedStrings.xml" ||
                        (name.startsWith("xl/worksheets/") && name.endsWith(".xml"))
                    if (!pick) continue
                    val buf = ByteArrayOutputStream()
                    val chunk = ByteArray(16 * 1024)
                    while (true) {
                        val n = zip.read(chunk)
                        if (n < 0) break
                        total += n
                        if (total > MAX_XML_BYTES) {
                            return Loaded(error = "文件内容太大，对应表一般只有几十行")
                        }
                        buf.write(chunk, 0, n)
                    }
                    wanted[name] = buf.toByteArray()
                }
            }
        } catch (e: Exception) {
            return Loaded(error = "这个 .xlsx 打不开：${e.message ?: "文件损坏"}")
        }

        val sheetNames = wanted.keys.filter { it.startsWith("xl/worksheets/") }.sorted()
        val sheetName = sheetNames.firstOrNull { it == "xl/worksheets/sheet1.xml" } ?: sheetNames.firstOrNull()
            ?: return Loaded(error = "这个 .xlsx 里没找到工作表")
        val sheetXml = String(wanted.getValue(sheetName), StandardCharsets.UTF_8)

        val shared = ArrayList<String>()
        wanted["xl/sharedStrings.xml"]?.let { raw ->
            val xml = String(raw, StandardCharsets.UTF_8)
            SHARED.findAll(xml).forEach { match ->
                val item = match.groupValues[1]
                val text = TEXT_NODE.findAll(item).joinToString("") { unescape(it.groupValues[1]) }
                shared += text
            }
        }

        val lines = ArrayList<String>()
        ROW.findAll(sheetXml).forEach { rowMatch ->
            val rowXml = rowMatch.groupValues[1]
            val cells = ArrayList<String>()
            var autoCol = 0
            CELL.findAll(rowXml).forEach { cellMatch ->
                val attrs = cellMatch.groupValues[1]
                val body = cellMatch.groupValues[2]
                val col = columnIndex(REF.findAll(attrs).firstOrNull()?.groupValues?.get(1)).takeIf { it >= 0 } ?: autoCol
                autoCol = col + 1
                while (cells.size <= col) cells += ""
                cells[col] = cellValue(attrs, body, shared)
            }
            while (cells.isNotEmpty() && cells.last().isEmpty()) cells.removeAt(cells.size - 1)
            if (cells.any { it.isNotEmpty() }) lines += cells.joinToString("\t")
        }
        if (lines.isEmpty()) {
            return Loaded(error = "这个 .xlsx 的 ${sheetName.substringAfterLast('/')} 里没读到内容（确认对应表在第一个工作表里）")
        }
        return Loaded(text = lines.joinToString("\n"))
    }

    private fun cellValue(attrs: String, body: String, shared: List<String>): String {
        if (body.isEmpty()) return ""
        val type = TYPE_ATTR.findAll(attrs).firstOrNull()?.groupValues?.get(1).orEmpty()
        val raw = TEXT_NODE.findAll(body).joinToString("") { unescape(it.groupValues[1]) }
        return when (type) {
            "s" -> {
                val index = VALUE_NODE.find(body)?.groupValues?.get(1)?.trim()?.toIntOrNull()
                shared.getOrNull(index ?: -1)?.trim().orEmpty()
            }
            "inlineStr", "str" -> raw.trim()
            else -> cleanNumber(unescape(VALUE_NODE.find(body)?.groupValues?.get(1).orEmpty())).trim()
        }
    }

    /** Excel 有时把整数存成 `2601.0`，把纯整数的 `.0` 去掉。 */
    private fun cleanNumber(raw: String): String {
        val value = raw.trim()
        if (!value.contains('.')) return value
        val dot = value.indexOf('.')
        val fraction = value.substring(dot + 1)
        if (fraction.isNotEmpty() && fraction.all { it == '0' }) return value.substring(0, dot)
        return value
    }

    /** `A` → 0、`B` → 1、`AA` → 26；认不出返回 -1。 */
    private fun columnIndex(letters: String?): Int {
        val value = letters?.trim().orEmpty()
        if (value.isEmpty()) return -1
        var index = 0
        value.forEach { ch ->
            val upper = ch.uppercaseChar()
            if (upper !in 'A'..'Z') return -1
            index = index * 26 + (upper - 'A' + 1)
        }
        return index - 1
    }

    // ------------------------------------------------------------------ 小工具

    private fun startsWith(bytes: ByteArray, magic: ByteArray): Boolean {
        if (bytes.size < magic.size) return false
        for (i in magic.indices) if (bytes[i] != magic[i]) return false
        return true
    }

    private fun unescape(raw: String): String {
        if ('&' !in raw) return raw
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c != '&') {
                sb.append(c)
                i++
                continue
            }
            val semi = raw.indexOf(';', i + 1)
            if (semi < 0) {
                sb.append(c)
                i++
                continue
            }
            val entity = raw.substring(i + 1, semi)
            val decoded: String? = when {
                entity == "amp" -> "&"
                entity == "lt" -> "<"
                entity == "gt" -> ">"
                entity == "quot" -> "\""
                entity == "apos" -> "'"
                entity.startsWith("#x") || entity.startsWith("#X") ->
                    entity.substring(2).toIntOrNull(16)?.let { String(Character.toChars(it)) }
                entity.startsWith("#") ->
                    entity.substring(1).toIntOrNull()?.let { String(Character.toChars(it)) }
                else -> null
            }
            if (decoded != null) {
                sb.append(decoded)
                i = semi + 1
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }

    private val PREFIX = "(?:[A-Za-z0-9]+:)?"
    private val DOT = setOf(RegexOption.DOT_MATCHES_ALL)
    private val ROW = Regex("<${PREFIX}row\\b[^>]*>(.*?)</${PREFIX}row>", DOT)
    private val CELL = Regex("<${PREFIX}c\\b([^>]*?)(?:/>|>(.*?)</${PREFIX}c>)", DOT)
    private val SHARED = Regex("<${PREFIX}si\\b[^>]*>(.*?)</${PREFIX}si>", DOT)
    private val TEXT_NODE = Regex("<${PREFIX}t\\b[^>]*>(.*?)</${PREFIX}t>", DOT)
    private val VALUE_NODE = Regex("<${PREFIX}v\\b[^>]*>(.*?)</${PREFIX}v>", DOT)
    private val REF = Regex("\\br=\"([A-Za-z]+)\\d+\"")
    private val TYPE_ATTR = Regex("\\bt=\"([^\"]*)\"")
}
