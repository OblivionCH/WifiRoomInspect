package com.fieldops.wifiinspect.data

/**
 * GitHub 下载镜像：把发布资产的直链换一个入口再请求一次。
 *
 * 现场国内网络连 GitHub 不稳定（直连会 302 到 `release-assets.githubusercontent.com`，
 * 经常超时或下一半断），所以下载 / 读清单时按顺序多试几条线路：
 * **自定义镜像（填了才加）→ 内置镜像 → 直连（最后兜底）**。
 *
 * 安全上不靠镜像：「包对不对」始终由清单里的 `size` + `sha256` 说话。镜像传坏了 /
 * 给错文件会在校验那一步失败、删包并换下一条线路，不会装进手机。
 *
 * 只代理 `github.com` 的 release 资产地址（`/releases/download/...` 与
 * `/releases/latest/download/...`）：自定义更新源自己托管的地址不能乱加前缀。
 */
object UpdateMirror {

    /**
     * 内置镜像前缀（2026-12-16 实测可下本仓库 1.17.1 资产）。
     * 镜像站会变；失效了只是多一次失败重试，用户仍可在「更新源」里填自己的前缀。
     */
    val DEFAULT_PREFIXES: List<String> = listOf(
        "https://ghfast.top/",
        "https://gh-proxy.com/",
        "https://gh-proxy.org/"
    )

    /** 一条下载线路。 */
    data class Route(
        /** 实际请求的地址。 */
        val url: String,
        /** 界面提示用的来源名：`直连` 或 `镜像 ghfast.top`。 */
        val label: String,
        /** true = 走镜像（不是直接连 GitHub）。 */
        val mirror: Boolean
    )

    /**
     * 按尝试顺序列出线路（去重）：
     * - 不是 GitHub release 资产直链 → 只有原地址一条；
     * - 填了合法自定义前缀 → 自定义镜像 → 内置镜像 → 直连（最后兜底）；
     * - 没填 → 内置镜像 → 直连（最后兜底）。
     *
     * 国内网络直连 GitHub 资产经常不稳，所以直连不再排第一，只留作镜像都不通时的最后一条。
     */
    fun routes(url: String, customPrefix: String = ""): List<Route> {
        val clean = url.trim()
        val direct = Route(clean, DIRECT_LABEL, mirror = false)
        if (!isGitHubReleaseAsset(clean)) return listOf(direct)

        val routes = ArrayList<Route>(2 + DEFAULT_PREFIXES.size)
        val seen = HashSet<String>()
        fun addMirror(prefix: String) {
            val candidate = apply(prefix, clean)
            if (!UpdateManifest.isHttpUrl(candidate)) return
            if (seen.add(candidate)) {
                routes += Route(candidate, "镜像 ${hostOf(candidate)}", mirror = true)
            }
        }

        val custom = customPrefix.trim()
        if (custom.isNotEmpty() && validatePrefix(custom) == null) addMirror(custom)
        for (prefix in DEFAULT_PREFIXES) addMirror(prefix)
        if (seen.add(clean)) routes += direct
        return routes
    }

    /** 是不是 `github.com` 的发布资产直链。 */
    fun isGitHubReleaseAsset(url: String): Boolean {
        val clean = url.trim()
        val lower = clean.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false
        val afterScheme = clean.substringAfter("://")
        if (afterScheme.any { it.isWhitespace() || it.code < 0x20 }) return false
        val host = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#').lowercase()
        val hostName = host.substringBefore(':')
        if (hostName != "github.com" && hostName != "www.github.com") return false
        val path = afterScheme.substringAfter('/', "")
        return path.contains("/releases/download/") || path.contains("/releases/latest/download/")
    }

    /**
     * 拼出镜像地址。
     *
     * - 占位符 `{url}`：替换成原地址（适合 `https://my.proxy/?url={url}` 这种带参数的）；
     * - 否则当成前缀：`https://ghfast.top/` + 原地址（末尾缺 `/` 会自动补一个）。
     */
    fun apply(prefix: String, url: String): String {
        val p = prefix.trim()
        if (p.isEmpty()) return url
        if (p.contains("{url}")) return p.replace("{url}", url)
        return when {
            p.endsWith("/") || p.endsWith("=") || p.endsWith("?") || p.endsWith("&") -> p + url
            else -> "$p/$url"
        }
    }

    /**
     * 校验用户填的镜像前缀。返回 null = 可以用；空串合法（= 用内置镜像 + 直连兜底）。
     */
    fun validatePrefix(prefix: String?): String? {
        val clean = prefix?.trim().orEmpty()
        if (clean.isEmpty()) return null
        if (clean.length > MAX_PREFIX_LENGTH) return "镜像地址太长了，检查是不是粘多了内容"
        if (clean.any { it.isWhitespace() || it.code < 0x20 }) return "镜像地址里不能有空格或换行"
        val lower = clean.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return "镜像地址要以 http:// 或 https:// 开头"
        }
        val probe = clean.replace("{url}", "https://github.com/a/b")
        if (!UpdateManifest.isHttpUrl(probe)) return "镜像地址不完整，检查域名和路径"
        if (clean.contains("{url}") && clean.substringAfter("://").substringBefore('/').contains('{')) {
            return "镜像地址的域名里不能放 {url} 占位符"
        }
        return null
    }

    private fun hostOf(url: String): String {
        val after = url.trim().substringAfter("://", "")
        val host = after.substringBefore('/').substringBefore('?').substringBefore('#')
        return host.ifEmpty { "镜像" }
    }

    const val MAX_PREFIX_LENGTH = 300

    private const val DIRECT_LABEL = "直连"
}
