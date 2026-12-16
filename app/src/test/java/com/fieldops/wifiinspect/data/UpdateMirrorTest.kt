package com.fieldops.wifiinspect.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * GitHub 下载镜像：线路生成、前缀拼装与校验、只代理 GitHub 发布资产。
 *
 * 镜像只是「换条路再下一次」——每一步最终都要过清单的 size + sha256，
 * 所以这里钉住的是：别把非 GitHub 地址乱加前缀、自定义镜像最优先且不重复、
 * 内置镜像排在直连前面（直连最后兜底）、坏前缀（会把地址拼成非法 URL）在保存前就挡住。
 */
class UpdateMirrorTest {

    private val apk = "https://github.com/OblivionCH/WifiRoomInspect/releases/download/1.18.0/ClassroomInspect-1.18.0.apk"

    @Test
    fun `非 GitHub 地址只走直连`() {
        val routes = UpdateMirror.routes("https://example.com/app.apk", "https://ghfast.top/")
        assertEquals(1, routes.size)
        assertEquals("https://example.com/app.apk", routes[0].url)
        assertEquals("直连", routes[0].label)
        assertFalse(routes[0].mirror)
    }

    @Test
    fun `只认 github 发布资产直链`() {
        assertTrue(UpdateMirror.isGitHubReleaseAsset(apk))
        assertTrue(UpdateMirror.isGitHubReleaseAsset("https://www.github.com/a/b/releases/download/v1/x.apk"))
        assertTrue(
            UpdateMirror.isGitHubReleaseAsset(
                "http://github.com/OblivionCH/WifiRoomInspect/releases/latest/download/update.json"
            )
        )
        assertFalse(UpdateMirror.isGitHubReleaseAsset("https://raw.githubusercontent.com/a/b/main/x.apk"))
        assertFalse(UpdateMirror.isGitHubReleaseAsset("https://api.github.com/repos/a/b/releases/latest"))
        assertFalse(UpdateMirror.isGitHubReleaseAsset("https://github.com/a/b/archive/refs/tags/v1.zip"))
        assertFalse(UpdateMirror.isGitHubReleaseAsset("https://github.com.evil.com/a/b/releases/download/v1/x.apk"))
        assertFalse(UpdateMirror.isGitHubReleaseAsset("ftp://github.com/a/b/releases/download/v1/x.apk"))
        assertFalse(UpdateMirror.isGitHubReleaseAsset("not a url"))
    }

    @Test
    fun `默认顺序是先内置镜像 直连兜底`() {
        val routes = UpdateMirror.routes(apk)
        assertEquals(1 + UpdateMirror.DEFAULT_PREFIXES.size, routes.size)
        assertEquals("https://ghfast.top/$apk", routes[0].url)
        assertEquals("镜像 ghfast.top", routes[0].label)
        assertTrue(routes[0].mirror)
        assertEquals("https://gh-proxy.com/$apk", routes[1].url)
        assertEquals("https://gh-proxy.org/$apk", routes[2].url)
        assertEquals(apk, routes.last().url)
        assertEquals("直连", routes.last().label)
        assertFalse(routes.last().mirror)
        routes.forEach { assertTrue(UpdateManifest.isHttpUrl(it.url)) }
    }

    @Test
    fun `自定义镜像排最前 再内置 最后直连`() {
        val routes = UpdateMirror.routes(apk, "https://my.proxy/?url={url}")
        assertEquals(2 + UpdateMirror.DEFAULT_PREFIXES.size, routes.size)
        assertEquals("https://my.proxy/?url=$apk", routes[0].url)
        assertEquals("镜像 my.proxy", routes[0].label)
        assertTrue(routes[0].mirror)
        assertEquals("https://ghfast.top/$apk", routes[1].url)
        assertEquals("https://gh-proxy.com/$apk", routes[2].url)
        assertEquals("https://gh-proxy.org/$apk", routes[3].url)
        assertEquals(apk, routes.last().url)
        assertEquals("直连", routes.last().label)
        assertFalse(routes.last().mirror)
    }

    @Test
    fun `国内网络下直连永远排最后兜底`() {
        listOf("", "https://my.proxy/?url={url}", "https://ghfast.top/", "ftp://bad.mirror/").forEach { custom ->
            val routes = UpdateMirror.routes(apk, custom)
            val last = routes.last()
            assertEquals(apk, last.url)
            assertEquals("直连", last.label)
            assertFalse(last.mirror)
            assertTrue(routes.dropLast(1).isNotEmpty())
            assertTrue(routes.dropLast(1).all { it.mirror })
        }
    }

    @Test
    fun `自定义镜像和内置重复时去重`() {
        val routes = UpdateMirror.routes(apk, "  https://ghfast.top/  ")
        assertEquals(1 + UpdateMirror.DEFAULT_PREFIXES.size, routes.size)
        assertEquals("https://ghfast.top/$apk", routes[0].url)
        assertEquals("https://gh-proxy.com/$apk", routes[1].url)
        assertEquals(apk, routes.last().url)
        assertEquals(1, routes.count { it.url == "https://ghfast.top/$apk" })
    }

    @Test
    fun `非法自定义前缀被忽略`() {
        val routes = UpdateMirror.routes(apk, "ftp://bad.mirror/")
        assertEquals(1 + UpdateMirror.DEFAULT_PREFIXES.size, routes.size)
        assertEquals("https://ghfast.top/$apk", routes[0].url)
        assertEquals(apk, routes.last().url)
        assertFalse(routes.last().mirror)
        val spaced = UpdateMirror.routes(apk, "https://bad mirror/")
        assertEquals(routes.size, spaced.size)
        assertTrue(spaced.none { it.url.contains("bad") })
    }

    @Test
    fun `拼镜像地址的三种写法`() {
        assertEquals("https://x.com/https://a/b.apk", UpdateMirror.apply("https://x.com/", "https://a/b.apk"))
        assertEquals("https://x.com/https://a/b.apk", UpdateMirror.apply("https://x.com", "https://a/b.apk"))
        assertEquals(
            "https://x.com/?url=https://a/b.apk",
            UpdateMirror.apply("https://x.com/?url=", "https://a/b.apk")
        )
        assertEquals(
            "https://x.com/fetch?u=https://a/b.apk",
            UpdateMirror.apply("https://x.com/fetch?u={url}", "https://a/b.apk")
        )
        assertEquals("https://a/b.apk", UpdateMirror.apply("   ", "https://a/b.apk"))
    }

    @Test
    fun `latest 固定清单地址也能走镜像`() {
        val latest = "https://github.com/OblivionCH/WifiRoomInspect/releases/latest/download/update.json"
        val routes = UpdateMirror.routes(latest)
        assertEquals(1 + UpdateMirror.DEFAULT_PREFIXES.size, routes.size)
        assertEquals("https://ghfast.top/$latest", routes[0].url)
        assertEquals(latest, routes.last().url)
        assertFalse(routes.last().mirror)
    }

    @Test
    fun `镜像前缀校验`() {
        assertNull(UpdateMirror.validatePrefix(null))
        assertNull(UpdateMirror.validatePrefix("   "))
        assertNull(UpdateMirror.validatePrefix("https://ghfast.top/"))
        assertNull(UpdateMirror.validatePrefix("http://192.168.1.2:8080/"))
        assertNull(UpdateMirror.validatePrefix("https://my.proxy/?url={url}"))
        assertNotNull(UpdateMirror.validatePrefix("ftp://ghfast.top/"))
        assertNotNull(UpdateMirror.validatePrefix("ghfast.top"))
        assertNotNull(UpdateMirror.validatePrefix("https://gh fast.top/"))
        assertNotNull(UpdateMirror.validatePrefix("https://ghfast.top/a\nb"))
        assertNotNull(UpdateMirror.validatePrefix("https://"))
        assertNotNull(UpdateMirror.validatePrefix("https:///update.json"))
        assertNotNull(UpdateMirror.validatePrefix("https://{url}/"))
        val longError = UpdateMirror.validatePrefix("https://x.com/" + "a".repeat(UpdateMirror.MAX_PREFIX_LENGTH + 1))
        assertNotNull(longError)
        assertTrue(longError!!.contains("太长"))
    }
}
