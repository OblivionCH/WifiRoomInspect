package com.fieldops.wifiinspect.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * 一份可安装的新版本描述。两种来源共用这一个结构：
 *
 * 1. **自定义 `update.json`**（最完整，字段全由这份清单说了算）：
 * ```json
 * {
 *   "versionCode": 42,
 *   "versionName": "1.17.0",
 *   "apkUrl": "https://example.com/ClassroomInspect-1.17.0.apk",
 *   "size": 7123456,
 *   "sha256": "64位小写十六进制",
 *   "notes": "更新说明"
 * }
 * ```
 * 2. **GitHub Releases**：`releases/latest` 里如果挂了 `update.json` 资产就以它为准；
 *    没挂就退而求其次，从 tag / 正文 / apk 资产里凑一份（见 [UpdateManifest.parseGitHubRelease]）。
 *
 * [versionCode] 为 0 表示「清单没给版本码」，这时只能用 [versionName] 的 x.y.z 比较，
 * 见 [isNewerThan]。
 */
data class UpdateRelease(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val sizeBytes: Long = 0L,
    /** 小写十六进制；空串 = 清单没给，跳过哈希校验（仍会校验大小）。 */
    val sha256: String = "",
    val notes: String = ""
) {

    /**
     * 这个版本比本机新吗？
     *
     * **有 versionCode 就只认 versionCode**：Android 的覆盖安装看的就是它，
     * versionName 改成什么样都不能让系统认成升级（`versionCode` 不大于已装的会直接
     * 报「应用未安装」）。只有清单确实没给版本码时才退回 x.y.z 逐段数字比较。
     */
    fun isNewerThan(localVersionCode: Int, localVersionName: String): Boolean {
        if (versionCode > 0) return versionCode > localVersionCode
        val remote = UpdateManifest.parseVersionName(versionName) ?: return false
        val local = UpdateManifest.parseVersionName(localVersionName) ?: return false
        return UpdateManifest.compareVersions(remote, local) > 0
    }
}

/**
 * GitHub `releases/latest` 里我们关心的那几样。纯数据，解析见 [UpdateManifest.parseGitHubRelease]。
 */
data class GitHubRelease(
    val tag: String,
    val notes: String,
    val apkUrl: String,
    val apkSize: Long,
    /** 来自资产的 `digest`（`sha256:...`），GitHub 没给时为空串。 */
    val apkSha256: String,
    /** 发布里附带的 `update.json` 资产地址；没有为 null。 */
    val manifestAssetUrl: String?
)

/**
 * 版本清单的解析与比较。**不碰网络、不碰 Android**，全部能在 JVM 单测里直接跑。
 */
object UpdateManifest {

    private const val MAX_NOTES_LENGTH = 4000

    /** 正文里写版本码的标记，例如 `versionCode: 42` 或 `<!-- versionCode=42 -->`。 */
    private val VERSION_CODE_MARKER = Regex("(?i)versionCode\\s*[:=]\\s*(\\d+)")

    private val SHA256_HEX = Regex("^[0-9a-f]{64}$")

    /**
     * 解析自定义 `update.json`。任何一处不对都抛 [UpdateException]，文案固定见 [UpdateError]。
     */
    fun parse(jsonText: String): UpdateRelease {
        val root = runCatching { JSONObject(jsonText.trim()) }.getOrNull()
            ?: throw UpdateException(UpdateError.BAD_MANIFEST)

        val versionName = str(root, "versionName").removePrefix("v").removePrefix("V").trim()
        val versionCode = intOf(root, "versionCode")
        val apkUrl = str(root, "apkUrl")
        val size = longOf(root, "size").coerceAtLeast(0L)
        val sha256 = str(root, "sha256").lowercase()
        val notes = str(root, "notes").take(MAX_NOTES_LENGTH)

        if (versionName.isEmpty()) throw UpdateException(UpdateError.BAD_MANIFEST)
        if (versionCode <= 0 && parseVersionName(versionName) == null) {
            throw UpdateException(UpdateError.BAD_MANIFEST)
        }
        if (!isHttpUrl(apkUrl)) throw UpdateException(UpdateError.BAD_MANIFEST)
        if (sha256.isNotEmpty() && !isSha256Hex(sha256)) throw UpdateException(UpdateError.BAD_MANIFEST)

        return UpdateRelease(
            versionCode = versionCode.coerceAtLeast(0),
            versionName = versionName,
            apkUrl = apkUrl,
            sizeBytes = size,
            sha256 = sha256,
            notes = notes
        )
    }

    /**
     * 解析 GitHub `GET /repos/{owner}/{repo}/releases/latest` 的响应。
     *
     * 资产规则：
     * - `update.json`：有就优先用它（能写全 versionCode 和 sha256，是最准的）
     * - 其它以 `.apk` 结尾的第一个资产：给兜底用
     */
    fun parseGitHubRelease(jsonText: String): GitHubRelease {
        val root = runCatching { JSONObject(jsonText.trim()) }.getOrNull()
            ?: throw UpdateException(UpdateError.BAD_MANIFEST)

        val tag = str(root, "tag_name")
        if (tag.isEmpty()) throw UpdateException(UpdateError.BAD_MANIFEST)
        val notes = str(root, "body").take(MAX_NOTES_LENGTH)

        var manifestAssetUrl: String? = null
        var apkUrl = ""
        var apkSize = 0L
        var apkSha256 = ""
        val assets = root.optJSONArray("assets") ?: JSONArray()
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = str(asset, "name")
            val url = str(asset, "browser_download_url")
            if (url.isEmpty() || !isHttpUrl(url)) continue
            if (name.equals("update.json", ignoreCase = true)) {
                if (manifestAssetUrl == null) manifestAssetUrl = url
                continue
            }
            if (!name.endsWith(".apk", ignoreCase = true)) continue
            if (apkUrl.isNotEmpty()) continue
            apkUrl = url
            apkSize = longOf(asset, "size").coerceAtLeast(0L)
            apkSha256 = digestSha256Of(asset)
        }

        if (apkUrl.isEmpty()) throw UpdateException(UpdateError.NO_APK)

        return GitHubRelease(
            tag = tag,
            notes = notes,
            apkUrl = apkUrl,
            apkSize = apkSize,
            apkSha256 = apkSha256,
            manifestAssetUrl = manifestAssetUrl
        )
    }

    /**
     * 没挂 `update.json` 时的兜底：从 tag / 正文标记 / apk 资产凑出 [UpdateRelease]。
     *
     * - versionName 取 tag 去掉前导 `v`
     * - versionCode 从正文里找 `versionCode: 42`（大小写不敏感）；找不到就留 0，走版号串比较
     */
    fun releaseFromGitHub(gh: GitHubRelease): UpdateRelease {
        val versionName = gh.tag.trim().removePrefix("v").removePrefix("V").trim()
        if (versionName.isEmpty()) throw UpdateException(UpdateError.BAD_MANIFEST)
        val versionCode = parseVersionCodeMarker(gh.notes)
        if (versionCode <= 0 && parseVersionName(versionName) == null) {
            throw UpdateException(UpdateError.BAD_MANIFEST)
        }
        return UpdateRelease(
            versionCode = versionCode,
            versionName = versionName,
            apkUrl = gh.apkUrl,
            sizeBytes = gh.apkSize,
            sha256 = gh.apkSha256,
            notes = gh.notes
        )
    }

    /** 从 Release 正文里读 `versionCode: 42`；没有返回 0。 */
    fun parseVersionCodeMarker(notes: String): Int =
        VERSION_CODE_MARKER.find(notes)?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf { it > 0 } ?: 0

    /**
     * `1.17.0` / `v1.17.0` → `[1, 17, 0]`；任何一段不是纯数字就返回 null。
     *
     * 允许 1~4 段：`1.17` 和 `1.17.0` 等价（缺的段按 0 补齐，见 [compareVersions]）。
     */
    fun parseVersionName(name: String): List<Int>? {
        val clean = name.trim().removePrefix("v").removePrefix("V").trim()
        if (clean.isEmpty()) return null
        val parts = clean.split('.')
        if (parts.isEmpty() || parts.size > 4) return null
        val numbers = ArrayList<Int>(parts.size)
        for (part in parts) {
            if (part.isEmpty() || !part.all { it in '0'..'9' }) return null
            val value = part.toIntOrNull() ?: return null
            numbers += value
        }
        return numbers
    }

    /** 逐段数字比较，短的补 0；返回负数 / 0 / 正数（和 `compareTo` 一个语义）。 */
    fun compareVersions(a: List<Int>, b: List<Int>): Int {
        val size = maxOf(a.size, b.size)
        for (i in 0 until size) {
            val left = a.getOrElse(i) { 0 }
            val right = b.getOrElse(i) { 0 }
            if (left != right) return left.compareTo(right)
        }
        return 0
    }

    /** 只认 http / https，且得有主机名。 */
    fun isHttpUrl(url: String): Boolean {
        val clean = url.trim()
        val lower = clean.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false
        if (clean.any { it.isWhitespace() || it.code < 0x20 }) return false
        val rest = clean.substringAfter("://")
        val host = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        return host.isNotEmpty() && !host.startsWith(":") && !host.startsWith(".")
    }

    fun isSha256Hex(text: String): Boolean = SHA256_HEX.matches(text)

    /** 给弹窗显示用：`6.6 MB` / `512 KB` / `0 B`。 */
    fun formatSize(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return "${oneDecimal(kb)} KB"
        val mb = kb / 1024.0
        if (mb < 1024) return "${oneDecimal(mb)} MB"
        return "${oneDecimal(mb / 1024.0)} GB"
    }

    private fun oneDecimal(value: Double): String {
        val rounded = Math.round(value * 10.0) / 10.0
        return if (rounded == Math.floor(rounded)) rounded.toLong().toString()
        else String.format(java.util.Locale.US, "%.1f", rounded)
    }

    private fun digestSha256Of(asset: JSONObject): String {
        val digest = str(asset, "digest").lowercase()
        if (!digest.startsWith("sha256:")) return ""
        val hex = digest.removePrefix("sha256:").trim()
        return if (isSha256Hex(hex)) hex else ""
    }

    /** `optString` 在字段是 JSON `null` 时会返回字面量 "null"，所以统一走这里。 */
    private fun str(obj: JSONObject, key: String): String =
        if (!obj.has(key) || obj.isNull(key)) "" else obj.optString(key).trim()

    private fun intOf(obj: JSONObject, key: String): Int {
        if (!obj.has(key) || obj.isNull(key)) return 0
        return obj.optInt(key, 0).takeIf { it > 0 } ?: 0
    }

    private fun longOf(obj: JSONObject, key: String): Long {
        if (!obj.has(key) || obj.isNull(key)) return 0L
        val direct = obj.optLong(key, 0L)
        if (direct > 0L) return direct
        // 有些手写清单会把数字写成字符串："size": "7123456"
        return obj.optString(key).trim().toLongOrNull()?.takeIf { it > 0L } ?: 0L
    }
}
