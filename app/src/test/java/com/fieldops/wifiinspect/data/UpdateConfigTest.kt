package com.fieldops.wifiinspect.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 自定义更新源地址（`update.json` 直链）的存取与校验。
 *
 * 留空是合法值（= 用默认 GitHub 发布源）；填了就必须是能解析的 http(s) 地址，
 * 免得保存了一个永远连不上的地址之后每次检查都失败还找不到原因。
 */
class UpdateConfigTest {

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
    private val config = UpdateConfig(store)

    @Test
    fun `默认没有自定义地址`() {
        assertEquals("", config.manifestUrl())
    }

    @Test
    fun `保存后去掉首尾空格`() {
        config.saveManifestUrl("  https://example.com/update.json  ")
        assertEquals("https://example.com/update.json", config.manifestUrl())
    }

    @Test
    fun `保存空串等于恢复默认`() {
        config.saveManifestUrl("https://example.com/update.json")
        config.saveManifestUrl("   ")
        assertEquals("", config.manifestUrl())
        assertTrue(store.map.isEmpty())
    }

    @Test
    fun `validateUrl 允许留空`() {
        assertNull(UpdateConfig.validateUrl(null))
        assertNull(UpdateConfig.validateUrl("   "))
    }

    @Test
    fun `validateUrl 接受 http 和 https`() {
        assertNull(UpdateConfig.validateUrl("https://example.com/update.json"))
        assertNull(UpdateConfig.validateUrl("http://192.168.1.5:8080/update.json"))
    }

    @Test
    fun `validateUrl 拒绝非 http 协议`() {
        val error = UpdateConfig.validateUrl("ftp://example.com/update.json")
        assertNotNull(error)
        assertTrue(error!!.contains("http"))
    }

    @Test
    fun `validateUrl 拒绝带空格或换行`() {
        assertNotNull(UpdateConfig.validateUrl("https://example.com/a b.json"))
        assertNotNull(UpdateConfig.validateUrl("https://example.com/a\nb.json"))
    }

    @Test
    fun `validateUrl 拒绝没有主机名`() {
        assertNotNull(UpdateConfig.validateUrl("https:///update.json"))
        assertNotNull(UpdateConfig.validateUrl("https://"))
    }

    @Test
    fun `validateUrl 拒绝超长地址`() {
        val error = UpdateConfig.validateUrl("https://example.com/" + "a".repeat(600))
        assertNotNull(error)
        assertTrue(error!!.contains("太长"))
    }

    @Test
    fun `默认没有自定义镜像前缀`() {
        assertEquals("", config.mirrorPrefix())
    }

    @Test
    fun `保存镜像前缀去掉首尾空格`() {
        config.saveMirrorPrefix("  https://ghfast.top/  ")
        assertEquals("https://ghfast.top/", config.mirrorPrefix())
    }

    @Test
    fun `清空镜像前缀不影响自定义清单地址`() {
        config.saveManifestUrl("https://example.com/update.json")
        config.saveMirrorPrefix("https://ghfast.top/")
        config.saveMirrorPrefix("   ")
        assertEquals("", config.mirrorPrefix())
        assertEquals("https://example.com/update.json", config.manifestUrl())
    }
}
