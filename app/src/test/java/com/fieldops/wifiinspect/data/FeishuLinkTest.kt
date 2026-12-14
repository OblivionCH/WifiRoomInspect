package com.fieldops.wifiinspect.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 从粘贴的链接里认出多维表格。
 *
 * 这一层的错误会直接变成"复制粘贴五分钟装不上去"，所以重点不是"能解析对的"，
 * 而是**错的时候说不说得清**：每种失败都要能把人推向下一步动作。
 */
class FeishuLinkTest {

    private val link = "https://partner.feishu.cn/base/bascnAbCdEf123?table=tblXyZ789&view=vewQ1"

    @Test
    fun `标准链接解析出两段 token`() {
        val result = FeishuLink.parse(link)
        assertTrue(result is FeishuLinkResult.Ok)
        val target = (result as FeishuLinkResult.Ok).target
        assertEquals("bascnAbCdEf123", target.appToken)
        assertEquals("tblXyZ789", target.tableId)
    }

    @Test
    fun `从聊天里复制带前后空格换行也能认`() {
        val result = FeishuLink.parse("\n   $link  \n")
        assertEquals("tblXyZ789", (result as FeishuLinkResult.Ok).target.tableId)
    }

    @Test
    fun `query 顺序打乱、缺 view 也不影响`() {
        val url = "https://x.feishu.cn/base/bascnABC123?from=share&table=tblAAA222"
        assertEquals("tblAAA222", (FeishuLink.parse(url) as FeishuLinkResult.Ok).target.tableId)
    }

    @Test
    fun `缺 table 参数要说清缺什么`() {
        val result = FeishuLink.parse("https://x.feishu.cn/base/bascnABC123")
        assertTrue(result is FeishuLinkResult.Invalid)
        assertTrue((result as FeishuLinkResult.Invalid).reason.contains("table="))
    }

    @Test
    fun `wiki 链接要拒绝并给出替代做法`() {
        val result = FeishuLink.parse("https://x.feishu.cn/wiki/wikcnABC123?table=tblAAA222")
        assertTrue(result is FeishuLinkResult.Invalid)
        val reason = (result as FeishuLinkResult.Invalid).reason
        assertTrue(reason.contains("wiki"))
        assertTrue(reason.contains("/base/"))
    }

    @Test
    fun `电子表格链接不要当成多维表格`() {
        val result = FeishuLink.parse("https://x.feishu.cn/sheets/shtcnABC123?sheet=abc")
        assertTrue(result is FeishuLinkResult.Invalid)
        assertTrue((result as FeishuLinkResult.Invalid).reason.contains("电子表格"))
    }

    @Test
    fun `文档链接和随便一句话都拒绝`() {
        assertTrue(FeishuLink.parse("https://x.feishu.cn/docx/doxcnABC123") is FeishuLinkResult.Invalid)
        assertTrue(FeishuLink.parse("飞书表格") is FeishuLinkResult.Invalid)
        assertTrue(FeishuLink.parse("") is FeishuLinkResult.Invalid)
        assertTrue(FeishuLink.parse(null) is FeishuLinkResult.Invalid)
    }

    @Test
    fun `base 后面那段太短说明复制少了`() {
        val result = FeishuLink.parse("https://x.feishu.cn/base/ba?table=tblAAA222")
        assertTrue(result is FeishuLinkResult.Invalid)
        assertTrue((result as FeishuLinkResult.Invalid).reason.contains("app_token"))
    }

    @Test
    fun `手输两段能成`() {
        val result = FeishuLink.of(" bascnAbCdEf123 ", " tblXyZ789 ")
        assertEquals("bascnAbCdEf123", (result as FeishuLinkResult.Ok).target.appToken)
    }

    @Test
    fun `手输的表 ID 忘了 tbl 前缀要提示`() {
        val result = FeishuLink.of("bascnAbCdEf123", "bascnAbCdEf123")
        assertTrue(result is FeishuLinkResult.Invalid)
        assertTrue((result as FeishuLinkResult.Invalid).reason.contains("tbl"))
    }

    @Test
    fun `打码方案不能漏出中间一段`() {
        val masked = FeishuLink.mask("bascnAbCdEf123")
        assertFalse(masked.contains("AbCdEf"))
        assertEquals("basc****23", masked)
        // 太短的整段遮掉，露头露尾就等于没遮
        assertEquals("****", FeishuLink.mask("tbl"))
        assertEquals("****", FeishuLink.mask(null))
    }

    @Test
    fun `target 的打印形式不带完整 token`() {
        val target = FeishuTarget("bascnAbCdEf123", "tblXyZ789")
        assertFalse(target.toString().contains("bascnAbCdEf123"))
        assertFalse(target.toString().contains("tblXyZ789"))
    }
}
