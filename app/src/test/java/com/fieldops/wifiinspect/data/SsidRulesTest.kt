package com.fieldops.wifiinspect.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** SSID 的清洗与校验（1.15.0）。手动设置、粘贴、模板三条路的最后一道闸。 */
class SsidRulesTest {

    @Test
    fun `首尾空白去掉_中间空格保留`() {
        assertEquals("HYZ 2501", SsidRules.normalize("  HYZ 2501 "))
        assertNull(SsidRules.validate("  HYZ 2501 "))
    }

    @Test
    fun `32字节刚好可以_33字节就超了`() {
        val ok = "A".repeat(32)
        assertNull(SsidRules.validate(ok))
        assertNotNull(SsidRules.validate("A".repeat(33)))
        assertTrue(SsidRules.validate("A".repeat(33))!!.contains("33 字节"))
    }

    @Test
    fun `中文按UTF8三字节算_十个字可以_十一个字就超了`() {
        val ten = "教室网络测试信号覆盖" // 10 个汉字 = 30 字节
        assertEquals(10, ten.length)
        assertNull(SsidRules.validate(ten))
        assertNotNull(SsidRules.validate(ten + "啊"))
    }

    @Test
    fun `空串报不能为空`() {
        assertNotNull(SsidRules.validate("   "))
    }

    @Test
    fun `控制字符不合法`() {
        assertNotNull(SsidRules.validate("HYZ\u00012501"))
    }
}
