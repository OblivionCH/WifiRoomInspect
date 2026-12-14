package com.fieldops.wifiinspect.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 凭证、绑定、token 的存取。
 *
 * 有两条**只能靠单测守**的底线：
 * 1. `app_secret` 不许出现在任何 `toString()` 里 —— 一次 `Log.d("$credentials")`
 *    就能把它写进 logcat，而 logcat 在不少机型上任意 App 可读
 * 2. 换凭证 / 换表必须把 token 和行缓存一起作废 —— 留着会把新学期第 15 周
 *    写到上学期那一行上，而且是静默的
 */
class FeishuConfigTest {

    /** 只活在一次测试里的假存储。真实现是 `SharedPreferences`，在 JVM 上是 Stub。 */
    private class FakeStore : KeyValueStore {
        val map = LinkedHashMap<String, String>()
        override fun getString(key: String): String? = map[key]
        override fun putString(key: String, value: String?) {
            if (value == null) map.remove(key) else map[key] = value
        }
        override fun remove(key: String) {
            map.remove(key)
        }
    }

    private val store = FakeStore()
    private val config = FeishuConfig(store)

    private val creds = FeishuCredentials("cli_a1b2c3d4e5f6", "s3cr3tValue0123456789abcdef")
    private val target = FeishuTarget("bascnAbCdEf123", "tblXyZ789")

    @Test
    fun `没填凭证时当作没配`() {
        assertNull(config.credentials())
        assertFalse(config.readyFor("s1"))
    }

    @Test
    fun `只填一半也当作没配`() {
        store.putString("feishu.appId", "cli_a1b2c3d4e5f6")
        // 半截凭证拿去请求只会得到 401，不如当没配
        assertNull(config.credentials())
    }

    @Test
    fun `凭证存取一轮`() {
        config.saveCredentials(creds)
        assertEquals(creds, config.credentials())
    }

    @Test
    fun `凭证的打印形式不含 secret`() {
        val text = creds.toString()
        assertFalse(text.contains(creds.appSecret))
        assertFalse(text.contains(creds.appId))
        assertTrue(text.contains("****"))
    }

    @Test
    fun `绑定按学校隔离`() {
        config.saveCredentials(creds)
        config.saveBinding("s1", target, "https://x.feishu.cn/base/bascnAbCdEf123?table=tblXyZ789")

        assertEquals(target, config.bindingOf("s1")?.target)
        assertNull(config.bindingOf("s2"))
        assertTrue(config.readyFor("s1"))
        assertFalse(config.readyFor("s2"))
    }

    @Test
    fun `解绑后不算配好`() {
        config.saveCredentials(creds)
        config.saveBinding("s1", target)
        config.clearBinding("s1")
        assertNull(config.bindingOf("s1"))
        assertFalse(config.readyFor("s1"))
    }

    @Test
    fun `换凭证要把 token 作废`() {
        config.saveCredentials(creds)
        config.saveToken("t-abc", System.currentTimeMillis() + 3_600_000L)
        assertTrue(config.token() != null)
        config.saveCredentials(creds.copy(appSecret = "anotherSecret0123456"))
        assertNull(config.token())
    }

    @Test
    fun `换表也要把 token 作废`() {
        config.saveCredentials(creds)
        config.saveBinding("s1", target)
        config.saveToken("t-abc", System.currentTimeMillis() + 3_600_000L)
        config.saveBinding("s1", FeishuTarget("bascnNEW999", "tblNEW999"))
        assertNull(config.token())
    }

    @Test
    fun `token 提前五分钟就算过期`() {
        val now = 1_800_000_000_000L
        config.saveToken("t-abc", now + 10 * 60_000L)
        assertTrue(config.token(now) != null)
        // 只剩 4 分钟：再用它去写，很可能在请求飞出去的路上就失效了
        assertNull(config.token(now + 6 * 60_000L))
        assertNull(config.token(now + 11 * 60_000L))
    }

    @Test
    fun `token 的打印形式也不含原文`() {
        val text = FeishuToken("t-abcdefghijklmn", 0L).toString()
        assertFalse(text.contains("t-abcdefghijklmn"))
    }

    @Test
    fun `凭证校验给的是能照着改的话`() {
        assertEquals("App ID 不能为空", FeishuConfig.validate("", "x"))
        assertTrue(FeishuConfig.validate("abc", "12345678")!!.contains("太短"))
        assertEquals("App Secret 不能为空", FeishuConfig.validate("cli_a1b2c3", ""))
        assertTrue(FeishuConfig.validate("cli_a1b2c3", "1234")!!.contains("太短"))
        // 填全了就放行，不做 cli_ 前缀的硬校验
        assertNull(FeishuConfig.validate("cli_a1b2c3", "12345678"))
        assertNull(FeishuConfig.validate("  别的格式也行  ", "12345678"))
    }

    @Test
    fun `前缀不对只提示不拦截`() {
        assertNull(FeishuConfig.hintOf("cli_a1b2c3"))
        assertNull(FeishuConfig.hintOf(""))
        assertTrue(FeishuConfig.hintOf("ou_12345678")!!.contains("cli_"))
    }
}
