package com.fieldops.wifiinspect.data

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import kotlinx.coroutines.CancellationException

/**
 * 在线升级里唯一碰 HTTP 的一层：读版本清单、下安装包。
 *
 * 和 [FeishuClient] 分开是因为用途完全不同：飞书同步要「教室 WiFi 不通就换流量」，
 * 而升级检查只需要走系统默认网络 —— 检查更新是用户主动发起的短请求，
 * 多链路切换只会让「没网」这件事拖上几十秒才报出来。错误一律翻成固定中文
 * （[UpdateError]），不把英文异常抛给界面。
 *
 * @param apiBase GitHub API 根地址，只给单测用（默认官方地址）
 * @param repo `owner/repo`
 */
class UpdateClient(
    private val apiBase: String = DEFAULT_API_BASE,
    private val repo: String = DEFAULT_REPO
) {

    /**
     * 读默认发布源（GitHub Releases 最新正式版）。
     *
     * 发布里如果附了 `update.json` 资产，就用它当清单（字段全、有精确 versionCode 和 sha256）；
     * 没附才从 tag / 正文 / apk 资产凑一份。
     */
    fun fetchLatestGitHub(): UpdateRelease {
        val json = fetchText(
            "$apiBase/repos/$repo/releases/latest",
            accept = "application/vnd.github+json"
        )
        val gh = UpdateManifest.parseGitHubRelease(json)
        val manifestUrl = gh.manifestAssetUrl
        return if (!manifestUrl.isNullOrBlank()) fetchManifest(manifestUrl)
        else UpdateManifest.releaseFromGitHub(gh)
    }

    /** 读自定义 `update.json` 直链。 */
    fun fetchManifest(url: String): UpdateRelease {
        if (!UpdateManifest.isHttpUrl(url)) throw UpdateException(UpdateError.BAD_MANIFEST)
        return UpdateManifest.parse(fetchText(url, accept = "application/json"))
    }

    /**
     * 下载安装包到 [target]，边下边回调进度，下完校验大小与 SHA-256。
     *
     * 校验不过或下载失败时会把 [target] **删掉**：半个包留在盘上，下次可能被当成下好的复用。
     *
     * @param onProgress 参数是（已下载字节, 总字节；总字节未知时为 0）
     * @param cancelled 返回 true 时中途停止
     */
    fun download(
        release: UpdateRelease,
        target: File,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
        cancelled: () -> Boolean = { false }
    ) {
        if (!UpdateManifest.isHttpUrl(release.apkUrl)) throw UpdateException(UpdateError.BAD_MANIFEST)
        val conn = open(urlOf(release.apkUrl), accept = "*/*")
        try {
            val code = responseCodeOf(conn)
            if (code !in 200..299) throw UpdateException(UpdateError.httpMessage(code))
            val total = conn.contentLengthLong.takeIf { it > 0L } ?: release.sizeBytes
            val summary = try {
                conn.inputStream.use { input ->
                    val output = try {
                        FileOutputStream(target)
                    } catch (e: IOException) {
                        throw UpdateException(UpdateError.SAVE_FAILED)
                    }
                    output.use { out ->
                        UpdateDownload.copyAndDigest(
                            input = input,
                            output = out,
                            onProgress = { done -> onProgress(done, total) },
                            cancelled = cancelled
                        )
                    }
                }
            } catch (e: UpdateException) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: UpdateWriteException) {
                throw UpdateException(UpdateError.SAVE_FAILED)
            } catch (e: SocketTimeoutException) {
                throw UpdateException(UpdateError.TIMEOUT)
            } catch (e: IOException) {
                throw UpdateException(UpdateError.DOWNLOAD_INTERRUPTED)
            }
            UpdateDownload.verify(summary, release.sizeBytes, release.sha256)
        } catch (e: Throwable) {
            runCatching { target.delete() }
            throw e
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    private fun fetchText(url: String, accept: String): String {
        val conn = open(urlOf(url), accept = accept)
        try {
            val code = responseCodeOf(conn)
            if (code !in 200..299) throw UpdateException(UpdateError.httpMessage(code))
            return try {
                conn.inputStream.use { stream ->
                    val reader = stream.bufferedReader(Charsets.UTF_8)
                    val sb = StringBuilder()
                    val buf = CharArray(4096)
                    while (true) {
                        val n = reader.read(buf)
                        if (n < 0) break
                        sb.append(buf, 0, n)
                        // 清单/接口响应不该有几百 KB；超了就是地址指到了别的东西
                        if (sb.length > MAX_TEXT_CHARS) throw UpdateException(UpdateError.BAD_MANIFEST)
                    }
                    sb.toString()
                }
            } catch (e: UpdateException) {
                throw e
            } catch (e: SocketTimeoutException) {
                throw UpdateException(UpdateError.TIMEOUT)
            } catch (e: IOException) {
                throw UpdateException(UpdateError.NETWORK)
            }
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    private fun open(url: URL, accept: String): HttpURLConnection {
        val conn = try {
            url.openConnection() as? HttpURLConnection
        } catch (e: IOException) {
            null
        } ?: throw UpdateException(UpdateError.NETWORK)
        conn.requestMethod = "GET"
        conn.connectTimeout = CONNECT_TIMEOUT_MS
        conn.readTimeout = READ_TIMEOUT_MS
        conn.instanceFollowRedirects = true
        // GitHub 接口要求带 User-Agent，否则直接 403
        conn.setRequestProperty("User-Agent", USER_AGENT)
        conn.setRequestProperty("Accept", accept)
        conn.setRequestProperty("Connection", "close")
        return conn
    }

    private fun responseCodeOf(conn: HttpURLConnection): Int = try {
        conn.responseCode
    } catch (e: SocketTimeoutException) {
        throw UpdateException(UpdateError.TIMEOUT)
    } catch (e: IOException) {
        throw UpdateException(UpdateError.NETWORK)
    }

    private fun urlOf(text: String): URL = try {
        URL(text)
    } catch (e: Exception) {
        throw UpdateException(UpdateError.BAD_MANIFEST)
    }

    companion object {
        const val DEFAULT_API_BASE = "https://api.github.com"
        const val DEFAULT_REPO = "OblivionCH/WifiRoomInspect"

        private const val USER_AGENT = "ClassroomInspect-Android"
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS = 20_000
        private const val MAX_TEXT_CHARS = 256 * 1024
    }
}
