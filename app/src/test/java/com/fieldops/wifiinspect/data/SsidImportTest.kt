package com.fieldops.wifiinspect.data

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「粘贴导入」的文件版（1.21.0）：Excel(.xlsx) / CSV / TSV 读成 SsidTable 吃得下的文本。
 *
 * 现场的表原本就是 Excel，让人再从 Excel 复制出来粘贴多一步就多一批贴错格式的。
 */
class SsidImportTest {

    @Test
    fun `csv 引号里的逗号不拆_双引号还原`() {
        val text = "2601,\"HYZ,01\",3F\r\n2602,\"HYZ \"\"A\"\"\",3F\n"
        assertEquals(
            "2601\tHYZ,01\t3F\n2602\tHYZ \"A\"\t3F",
            SsidImport.parseDelimited(text)
        )
    }

    @Test
    fun `tsv 分号 全角逗号 空行和注释`() {
        val text = "\n2601\tHYZ-01\t3F\n\n# 这行是说明\n// 这行也是\n2602;HYZ-02;4F\n2603，HYZ-03，4F\n"
        assertEquals(
            "2601\tHYZ-01\t3F\n# 这行是说明\n// 这行也是\n2602\tHYZ-02\t4F\n2603\tHYZ-03\t4F",
            SsidImport.parseDelimited(text)
        )
    }

    @Test
    fun `utf8 带 bom 和 gbk 的中文都能读`() {
        val text = "高一2601,HYZ-01,3楼"
        val utf8 = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            text.toByteArray(Charsets.UTF_8)
        assertEquals("高一2601\tHYZ-01\t3楼", SsidImport.fromBytes(utf8, "a.csv").text)

        // 中文 Excel 导出的 CSV 常是 GBK：UTF-8 严格解码失败后回退 GBK
        val gbkBytes = text.toByteArray(Charset.forName("GBK"))
        assertEquals("高一2601\tHYZ-01\t3楼", SsidImport.fromBytes(gbkBytes, "b.csv").text)
    }

    @Test
    fun `空文件 太大 老式xls 都给能看懂的提示`() {
        assertNotNull(SsidImport.fromBytes(ByteArray(0)).error)
        val tooBig = ByteArray(SsidImport.MAX_BYTES + 1)
        assertTrue(SsidImport.fromBytes(tooBig, "a.csv").error!!.contains("文件太大"))
        val xls = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte()) + ByteArray(64)
        assertTrue(SsidImport.fromBytes(xls, "a.xls").error!!.contains("另存为"))
    }

    @Test
    fun `不是 zip 的 xlsx 文件报打不开而不是崩`() {
        val loaded = SsidImport.fromBytes("2601 HYZ-01".toByteArray(), "对应表.xlsx")
        assertNotNull(loaded.error)
        assertNull(loaded.text)
    }

    @Test
    fun `xlsx 读共享字符串 内联字符串 数字和命名空间`() {
        val shared = """<?xml version="1.0" encoding="UTF-8"?>
            <sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <si><t>班号</t></si>
              <si><t xml:space="preserve">3楼</t></si>
              <si><t>A&amp;B</t></si>
            </sst>"""
        val sheet = """<?xml version="1.0" encoding="UTF-8"?>
            <x:worksheet xmlns:x="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <x:sheetData>
                <x:row r="1"><x:c r="A1" t="s"><x:v>0</x:v></x:c><x:c r="B1" t="s"><x:v>2</x:v></x:c></x:row>
                <x:row r="2"><x:c r="A2" t="inlineStr"><x:is><x:t>2601</x:t></x:is></x:c><x:c r="B2"><x:v>HYZ-01</x:v></x:c><x:c r="C2" t="s"><x:v>1</x:v></x:c></x:row>
                <x:row r="3"><x:c r="A3"><x:v>2501</x:v></x:c><x:c r="B3"><x:v>123.0</x:v></x:c></x:row>
              </x:sheetData>
            </x:worksheet>"""
        val bytes = xlsx(mapOf("xl/sharedStrings.xml" to shared, "xl/worksheets/sheet1.xml" to sheet))
        val loaded = SsidImport.fromBytes(bytes, "对应表.xlsx")
        assertNull(loaded.error)
        assertEquals("班号\tA&B\n2601\tHYZ-01\t3楼\n2501\t123", loaded.text)
    }

    @Test
    fun `xlsx 里没工作表或没内容给明确提示`() {
        val noSheet = xlsx(mapOf("docProps/app.xml" to "<Properties/>"))
        assertTrue(SsidImport.fromBytes(noSheet, "a.xlsx").error!!.contains("没找到工作表"))

        val emptySheet = xlsx(mapOf("xl/worksheets/sheet1.xml" to "<worksheet><sheetData/></worksheet>"))
        assertNotNull(SsidImport.fromBytes(emptySheet, "b.xlsx").error)
    }

    private fun xlsx(entries: Map<String, String>): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return bytes.toByteArray()
    }
}
