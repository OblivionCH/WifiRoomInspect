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
 * 多链路切换只会让「没网」这件事拖上几十秒才报出来。
 *
 * **GitHub 直连不稳，默认先走镜像**（见 [UpdateMirror]）：读清单 / 下安装包都按
 * 「自定义镜像（若填了）→ 内置镜像 → 直连（最后兜底）」逐条尝试；`update.json` 优先走
 * `releases/latest/download/update.json` 固定地址（不碰易限流的 GitHub API），
 * 只有这个地址取不到（旧发布没挂 `update.json`）才退回 API 解析。
 *
 * 错误一律翻成固定中文（[UpdateError]），不把英文异常抛给界面。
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
     * 顺序：
     * 1. 固定地址 `releases/latest/download/update.json`（自定义镜像若填 / 内置镜像 → 直连兜底）：最新发布只要附了
     *    `update.json` 就一步到位，不依赖 `api.github.com`，也不吃未登录 60 次/时的限流；
     * 2. 上面全失败再走 GitHub API `releases/latest`（兼容没挂 `update.json` 的旧发布：
     *    有 `update.json` 资产就以它为准，否则从 tag / 正文 / apk 资产凑一份）。
     */
    fun fetchLatestGitHub(mirrorPrefix: String = ""): UpdateRelease {
        val fixedManifestUrl = "https://github.com/$repo/releases/latest/download/update.json"
        var firstError: Throwable? = null
        try {
            return fetchManifest(fixedManifestUrl, mirrorPrefix)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            firstError = e
        }

        try {
            val json = fetchText(
                "$apiBase/repos/$repo/releases/latest",
                accept = "application/vnd.github+json"
            )
            val gh = UpdateManifest.parseGitHubRelease(json)
            val manifestUrl = gh.manifestAssetUrl
            return if (!manifestUrl.isNullOrBlank()) fetchManifest(manifestUrl, mirrorPrefix)
            else UpdateManifest.releaseFromGitHub(gh)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            throw firstError ?: e
        }
    }

    /** 读自定义 `update.json` 直链（GitHub release 资产同样按镜像 → 直连尝试）。 */
    fun fetchManifest(url: String, mirrorPrefix: String = ""): UpdateRelease {
        if (!UpdateManifest.isHttpUrl(url)) throw UpdateException(UpdateError.BAD_MANIFEST)
        val routes = UpdateMirror.routes(url, mirrorPrefix)
        var firstError: Throwable? = null
        for (route in routes) {
            try {
                return UpdateManifest.parse(fetchText(route.url, accept = "application/json"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (firstError == null) firstError = e
            }
        }
        throw firstError ?: UpdateException(UpdateError.BAD_MANIFEST)
    }

    /**
     * 下载安装包到 [target]，边下边回调进度，下完校验大小与 SHA-256。
     *
     * 线路按 [UpdateMirror.routes] 顺序尝试（自定义 / 内置镜像失败自动换下一条，直连最后兜底）；每条线路都从 0 重下，
     * 失败 / 校验不过立刻删掉 [target] 再换下一条 —— 半个包留在盘上，下次可能被当成下好的复用。
     * 镜像传坏了也会在 `verify` 失败后换下一条，不会装进手机。
     *
     * @param onProgress 参数是（已下载字节, 总字节；总字节未知时为 0）
     * @param cancelled 返回 true 时中途停止
     * @param mirrorPrefix 用户自定义镜像前缀；空串 = 先试内置镜像、直连兜底
     * @param onAttempt 每条线路开始前回调（第几条，从 0 起；线路说明），给界面提示换镜像用
     */
    fun download(
        release: UpdateRelease,
        target: File,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
        cancelled: () -> Boolean = { false },
        mirrorPrefix: String = "",
        onAttempt: (Int, UpdateMirror.Route) -> Unit = { _, _ -> }
    ) {
        if (!UpdateManifest.isHttpUrl(release.apkUrl)) throw UpdateException(UpdateError.BAD_MANIFEST)
        val routes = UpdateMirror.routes(release.apkUrl, mirrorPrefix)
        var firstError: Throwable? = null
        for ((index, route) in routes.withIndex()) {
            if (cancelled()) throw CancellationException("下载已取消")
            onAttempt(index, route)
            try {
                downloadOnce(release, route.url, target, onProgress, cancelled)
                return
            } catch (e: CancellationException) {
                runCatching { target.delete() }
                throw e
            } catch (e: Throwable) {
                runCatching { target.delete() }
                if (firstError == null) firstError = e
                // 存盘失败 / 清单不合法：换线路也没用，直接报
                val fatal = e is UpdateException &&
                    (e.message == UpdateError.SAVE_FAILED || e.message == UpdateError.BAD_MANIFEST)
                if (fatal || index == routes.lastIndex) throw firstError ?: e
            }
        }
        throw firstError ?: UpdateException(UpdateError.BAD_MANIFEST)
    }

    /** 单条线路下载 + 校验。失败由 [download] 删包并决定要不要换下一条。 */
    private fun downloadOnce(
        release: UpdateRelease,
        url: String,
        target: File,
        onProgress: (Long, Long) -> Unit,
        cancelled: () -> Boolean
    ) {
        val conn = open(urlOf(url), accept = "*/*")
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
