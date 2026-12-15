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
    fun `知识库里的多维表格解析出节点 token 和表 ID`() {
        // 真实链接（学校知识库里的表）。/wiki/ 后面是节点 token，不是 app_token ——
        // 要联网调 wiki get_node 换，所以解析结果单独一种，不能当 Ok 直接用
        val url = "https://hongyihs.feishu.cn/wiki/GINQweDDRieb2skchx3c4cz1nfc" +
            "?table=tblJkMHTFpZpzqVV&view=vewt50Iq8M"
        val result = FeishuLink.parse(url)
        assertTrue(result is FeishuLinkResult.Wiki)
        val wiki = result as FeishuLinkResult.Wiki
        assertEquals("GINQweDDRieb2skchx3c4cz1nfc", wiki.nodeToken)
        assertEquals("tblJkMHTFpZpzqVV", wiki.tableId)
    }

    @Test
    fun `知识库链接换行空格和参数顺序都不影响`() {
        val url = "\n https://x.feishu.cn/wiki/wikcnNode123?from=share&table=tblAAA222 \n"
        val wiki = FeishuLink.parse(url) as FeishuLinkResult.Wiki
        assertEquals("wikcnNode123", wiki.nodeToken)
        assertEquals("tblAAA222", wiki.tableId)
    }

    @Test
    fun `知识库链接缺 table 也要说清缺什么`() {
        val result = FeishuLink.parse("https://x.feishu.cn/wiki/wikcnNode123")
        assertTrue(result is FeishuLinkResult.Invalid)
        assertTrue((result as FeishuLinkResult.Invalid).reason.contains("table="))
    }

    @Test
    fun `知识库链接里的 table 不像表 ID 就拒绝`() {
        val wrong = FeishuLink.parse("https://x.feishu.cn/wiki/wikcnNode123?table=bascnWrong")
        assertTrue(wrong is FeishuLinkResult.Invalid)
        assertTrue((wrong as FeishuLinkResult.Invalid).reason.contains("tbl"))
        val short = FeishuLink.parse("https://x.feishu.cn/wiki/wi?table=tblAAA222")
        assertTrue(short is FeishuLinkResult.Invalid)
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
