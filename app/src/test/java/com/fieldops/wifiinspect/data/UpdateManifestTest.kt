package com.fieldops.wifiinspect.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 在线升级的清单解析、版本比较与固定中文错误。
 *
 * 这几条是「不测就一定会翻车」的地方：
 * - 版本比较必须认 `versionCode`（系统覆盖安装也认它）；清单没给版本码时才退回 x.y.z
 * - GitHub Releases 的三种资产组合（带 update.json / 只带 apk / 没 apk）都要有确定结果
 * - 异常原文（`java.net.UnknownHostException` 之类英文）绝不能漏到界面上
 */
class UpdateManifestTest {

    private val goodSha = "ab".repeat(32)

    // ---------------------------------------------------------------- update.json

    @Test
    fun `parse 完整清单`() {
        val json = """
            {
              "versionCode": 42,
              "versionName": "v1.17.0",
              "apkUrl": "https://example.com/ClassroomInspect-1.17.0.apk",
              "size": 7123456,
              "sha256": "${goodSha.uppercase()}",
              "notes": "  修复飞书列名；状态图提示  "
            }
        """.trimIndent()
        val release = UpdateManifest.parse(json)
        assertEquals(42, release.versionCode)
        assertEquals("1.17.0", release.versionName)
        assertEquals("https://example.com/ClassroomInspect-1.17.0.apk", release.apkUrl)
        assertEquals(7123456L, release.sizeBytes)
        assertEquals(goodSha, release.sha256)
        assertEquals("修复飞书列名；状态图提示", release.notes)
    }

    @Test
    fun `parse 可选字段可缺省`() {
        val release = UpdateManifest.parse(
            """{"versionCode": 42, "versionName": "1.17.0", "apkUrl": "https://example.com/a.apk"}"""
        )
        assertEquals(0L, release.sizeBytes)
        assertEquals("", release.sha256)
        assertEquals("", release.notes)
    }

    @Test
    fun `parse 数字写成字符串也能读`() {
        val release = UpdateManifest.parse(
            """{"versionCode": "42", "versionName": "1.17.0", "apkUrl": "https://example.com/a.apk", "size": "7123456"}"""
        )
        assertEquals(42, release.versionCode)
        assertEquals(7123456L, release.sizeBytes)
    }

    @Test
    fun `parse 不是 JSON 报固定中文`() {
        val error = assertThrows(UpdateException::class.java) {
            UpdateManifest.parse("<html>404</html>")
        }
        assertEquals(UpdateError.BAD_MANIFEST, error.message)
        assertFalse(error.message!!.contains("Exception"))
    }

    @Test
    fun `parse 缺 apkUrl 或不是 http 地址都拒绝`() {
        val missing = assertThrows(UpdateException::class.java) {
            UpdateManifest.parse("""{"versionCode": 42, "versionName": "1.17.0"}""")
        }
        assertEquals(UpdateError.BAD_MANIFEST, missing.message)

        val ftp = assertThrows(UpdateException::class.java) {
            UpdateManifest.parse(
                """{"versionCode": 42, "versionName": "1.17.0", "apkUrl": "ftp://example.com/a.apk"}"""
            )
        }
        assertEquals(UpdateError.BAD_MANIFEST, ftp.message)
    }

    @Test
    fun `parse sha256 不是 64 位十六进制拒绝`() {
        val error = assertThrows(UpdateException::class.java) {
            UpdateManifest.parse(
                """{"versionCode": 42, "versionName": "1.17.0", "apkUrl": "https://example.com/a.apk", "sha256": "abc123"}"""
            )
        }
        assertEquals(UpdateError.BAD_MANIFEST, error.message)
    }

    @Test
    fun `parse 既没有版本码也没有版号串拒绝`() {
        val error = assertThrows(UpdateException::class.java) {
            UpdateManifest.parse(
                """{"versionCode": 0, "versionName": "beta", "apkUrl": "https://example.com/a.apk"}"""
            )
        }
        assertEquals(UpdateError.BAD_MANIFEST, error.message)
    }

    @Test
    fun `parse 没有版本码但有版号串可以走比较`() {
        val release = UpdateManifest.parse(
            """{"versionName": "1.17.0", "apkUrl": "https://example.com/a.apk"}"""
        )
        assertEquals(0, release.versionCode)
        assertTrue(release.isNewerThan(41, "1.16.1"))
    }

    // ---------------------------------------------------------------- 版本比较

    @Test
    fun `有 versionCode 时只认 versionCode`() {
        val higherCode = UpdateRelease(versionCode = 42, versionName = "1.0.0", apkUrl = "https://e.com/a.apk")
        assertTrue(higherCode.isNewerThan(41, "9.9.9"))

        val sameCode = UpdateRelease(versionCode = 41, versionName = "2.0.0", apkUrl = "https://e.com/a.apk")
        assertFalse(sameCode.isNewerThan(41, "1.16.1"))
    }

    @Test
    fun `没有 versionCode 时按版号串逐段比较`() {
        fun release(name: String) = UpdateRelease(0, name, "https://e.com/a.apk")

        assertTrue(release("1.17.0").isNewerThan(41, "1.16.1"))
        assertFalse(release("1.16.1").isNewerThan(41, "1.16.1"))
        // 数字比较不是字符串比较：1.9.0 比 1.10.0 旧
        assertFalse(release("1.9.0").isNewerThan(41, "1.10.0"))
        assertTrue(release("1.10.0").isNewerThan(41, "1.9.0"))
        // 1.17 和 1.17.0 等价（短的一段补 0）
        assertFalse(release("1.17").isNewerThan(41, "1.17.0"))
        // 两边都认不出就当作「不是新版」，宁可不提示也不乱装
        assertFalse(release("beta").isNewerThan(41, "1.16.1"))
        assertFalse(release("1.17.0").isNewerThan(41, "unknown"))
    }

    @Test
    fun `parseVersionName 只收纯数字段`() {
        assertEquals(listOf(1, 17, 0), UpdateManifest.parseVersionName("v1.17.0"))
        assertEquals(listOf(2, 3), UpdateManifest.parseVersionName(" 2.3 "))
        assertNull(UpdateManifest.parseVersionName(""))
        assertNull(UpdateManifest.parseVersionName("1.17.x"))
        assertNull(UpdateManifest.parseVersionName("1..0"))
        assertNull(UpdateManifest.parseVersionName("1.2.3.4.5"))
    }

    // ---------------------------------------------------------------- GitHub Releases

    private fun githubJson(assets: String, body: String = "修复若干", tag: String = "v1.17.0"): String =
        """{"tag_name": "$tag", "body": "$body", "assets": [$assets]}"""

    private val apkAsset = """
        {
          "name": "ClassroomInspect-1.17.0.apk",
          "browser_download_url": "https://github.com/OblivionCH/WifiRoomInspect/releases/download/v1.17.0/ClassroomInspect-1.17.0.apk",
          "size": 7123456,
          "digest": "sha256:${"AB".repeat(32)}"
        }
    """.trimIndent()

    @Test
    fun `GitHub release 解析 apk 资产与 digest`() {
        val gh = UpdateManifest.parseGitHubRelease(githubJson(apkAsset, body = "修复若干\\nversionCode: 42"))
        assertEquals("v1.17.0", gh.tag)
        assertEquals(7123456L, gh.apkSize)
        assertEquals("ab".repeat(32), gh.apkSha256)
        assertNull(gh.manifestAssetUrl)

        val release = UpdateManifest.releaseFromGitHub(gh)
        assertEquals(42, release.versionCode)
        assertEquals("1.17.0", release.versionName)
        assertTrue(release.apkUrl.endsWith("ClassroomInspect-1.17.0.apk"))
        assertEquals("ab".repeat(32), release.sha256)
        assertTrue(release.notes.contains("versionCode: 42"))
    }

    @Test
    fun `GitHub release 带 update json 资产时给出资产地址`() {
        val manifestAsset = """
            {
              "name": "update.json",
              "browser_download_url": "https://github.com/OblivionCH/WifiRoomInspect/releases/download/v1.17.0/update.json",
              "size": 320
            }
        """.trimIndent()
        val gh = UpdateManifest.parseGitHubRelease(githubJson("$apkAsset, $manifestAsset"))
        assertEquals(
            "https://github.com/OblivionCH/WifiRoomInspect/releases/download/v1.17.0/update.json",
            gh.manifestAssetUrl
        )
        // 同时仍然认出 apk 资产
        assertTrue(gh.apkUrl.endsWith(".apk"))
    }

    @Test
    fun `GitHub release 没有 apk 报固定中文`() {
        val onlyJson = """{"name": "update.json", "browser_download_url": "https://github.com/x/y/update.json", "size": 10}"""
        val error = assertThrows(UpdateException::class.java) {
            UpdateManifest.parseGitHubRelease(githubJson(onlyJson))
        }
        assertEquals(UpdateError.NO_APK, error.message)
    }

    @Test
    fun `GitHub release 缺 tag 拒绝`() {
        val error = assertThrows(UpdateException::class.java) {
            UpdateManifest.parseGitHubRelease("""{"assets": []}""")
        }
        assertEquals(UpdateError.BAD_MANIFEST, error.message)
    }

    @Test
    fun `GitHub release 正文没写版本码则留 0 走版号串`() {
        val gh = UpdateManifest.parseGitHubRelease(githubJson(apkAsset, body = "只有说明，没有标记"))
        val release = UpdateManifest.releaseFromGitHub(gh)
        assertEquals(0, release.versionCode)
        assertTrue(release.isNewerThan(41, "1.16.1"))
        assertFalse(release.isNewerThan(42, "1.17.0"))
    }

    @Test
    fun `GitHub release 正文版本码标记兼容等号和注释写法`() {
        assertEquals(42, UpdateManifest.parseVersionCodeMarker("versionCode=42"))
        assertEquals(43, UpdateManifest.parseVersionCodeMarker("说明\n<!-- versionCode: 43 -->"))
        assertEquals(44, UpdateManifest.parseVersionCodeMarker("VERSIONCODE: 44"))
        assertEquals(0, UpdateManifest.parseVersionCodeMarker("没有标记"))
    }

    // ---------------------------------------------------------------- 其他小工具

    @Test
    fun `formatSize 给弹窗用`() {
        assertEquals("0 B", UpdateManifest.formatSize(0))
        assertEquals("512 B", UpdateManifest.formatSize(512))
        assertEquals("2 KB", UpdateManifest.formatSize(2048))
        assertEquals("1.5 KB", UpdateManifest.formatSize(1536))
        assertEquals("1 MB", UpdateManifest.formatSize(1024 * 1024))
        assertEquals("6.8 MB", UpdateManifest.formatSize(7123456))
        assertEquals("1 GB", UpdateManifest.formatSize(1024L * 1024 * 1024))
    }

    @Test
    fun `isHttpUrl 只认带主机名的 http 与 https`() {
        assertTrue(UpdateManifest.isHttpUrl("https://api.github.com/repos/a/b"))
        assertTrue(UpdateManifest.isHttpUrl("http://192.168.1.5:8080/update.json"))
        assertFalse(UpdateManifest.isHttpUrl("ftp://example.com/a.apk"))
        assertFalse(UpdateManifest.isHttpUrl("https://"))
        assertFalse(UpdateManifest.isHttpUrl("https:///update.json"))
        assertFalse(UpdateManifest.isHttpUrl("https://example.com/a b.apk"))
    }

    @Test
    fun `英文异常原文不能漏给用户`() {
        val error = IllegalStateException("java.net.UnknownHostException: Unable to resolve host api.github.com")
        val message = UpdateError.messageOf(error)
        assertEquals(UpdateError.FALLBACK, message)
        assertFalse(message.contains("Exception"))
        assertFalse(message.contains("java."))
        assertFalse(message.contains("api.github.com"))
    }

    @Test
    fun `UpdateException 自带中文原样返回`() {
        assertEquals(UpdateError.SHA_MISMATCH, UpdateError.messageOf(UpdateException(UpdateError.SHA_MISMATCH)))
        assertEquals(UpdateError.FALLBACK, UpdateError.messageOf(UpdateException("   ")))
    }

    @Test
    fun `HTTP 状态码翻译成固定中文`() {
        assertEquals(UpdateError.NOT_FOUND, UpdateError.httpMessage(404))
        assertEquals(UpdateError.RATE_LIMIT, UpdateError.httpMessage(403))
        assertEquals(UpdateError.RATE_LIMIT, UpdateError.httpMessage(429))
        val server = UpdateError.httpMessage(500)
        assertTrue(server.contains("HTTP 500"))
        assertTrue(server.contains("稍后"))
    }
}
