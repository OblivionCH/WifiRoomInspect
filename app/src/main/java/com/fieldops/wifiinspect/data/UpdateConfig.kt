package com.fieldops.wifiinspect.data

/**
 * 在线升级的配置：自定义版本清单地址（`update.json`）+ 可选下载镜像前缀。
 *
 * 清单默认留空 = 走 GitHub Releases（仓库 `OblivionCH/WifiRoomInspect` 的最新发布）。
 * 填了地址就**完全覆盖默认**：适合 GitHub 访问慢、或者想自己放一份清单到校内服务器的场景。
 *
 * 镜像前缀默认留空 = 按内置镜像 → 直连（最后兜底）的顺序自动尝试（见 [UpdateMirror]）；
 * 填了就**最先走这个镜像**（适合学校有自己搭的 GitHub 加速，或内置镜像都连不上）。
 *
 * 单独一个 SharedPreferences 文件（`update_prefs`），和飞书凭证、测试 App 选择都分开：
 * 清测试配置不会把更新源一起清掉。
 */
class UpdateConfig(private val store: KeyValueStore) {

    /** 自定义清单地址；空串表示用默认 GitHub 发布源。 */
    fun manifestUrl(): String = store.getString(KEY_MANIFEST_URL)?.trim().orEmpty()

    fun saveManifestUrl(url: String) {
        val clean = url.trim()
        if (clean.isEmpty()) store.remove(KEY_MANIFEST_URL) else store.putString(KEY_MANIFEST_URL, clean)
    }

    /** 自定义镜像前缀；空串表示先用内置镜像、直连兜底。 */
    fun mirrorPrefix(): String = store.getString(KEY_MIRROR_PREFIX)?.trim().orEmpty()

    fun saveMirrorPrefix(prefix: String) {
        val clean = prefix.trim()
        if (clean.isEmpty()) store.remove(KEY_MIRROR_PREFIX) else store.putString(KEY_MIRROR_PREFIX, clean)
    }

    companion object {
        const val PREFS_NAME = "update_prefs"

        private const val KEY_MANIFEST_URL = "update.manifestUrl"
        private const val KEY_MIRROR_PREFIX = "update.mirrorPrefix"

        const val MAX_URL_LENGTH = 500

        /**
         * 校验用户填的清单地址。返回 null = 可以保存；空串合法（= 恢复默认）。
         *
         * 不校验能不能连上、内容对不对 —— 那是点「检查更新」时网络层的事；
         * 这里只挡「明显填错了」这种一保存就会永远失败的情况。
         */
        fun validateUrl(url: String?): String? {
            val clean = url?.trim().orEmpty()
            if (clean.isEmpty()) return null
            if (clean.length > MAX_URL_LENGTH) return "地址太长了，检查是不是粘多了内容"
            if (clean.any { it.isWhitespace() || it.code < 0x20 }) return "地址里不能有空格或换行"
            val lower = clean.lowercase()
            if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
                return "清单地址要以 http:// 或 https:// 开头"
            }
            if (!UpdateManifest.isHttpUrl(clean)) return "清单地址不完整，检查域名和路径"
            return null
        }
    }
}
