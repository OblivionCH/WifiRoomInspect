package com.fieldops.wifiinspect.data

import android.content.SharedPreferences

/**
 * 一个极小的键值存储抽象。
 *
 * 存在的唯一理由是**让配置层能在纯 JVM 单测里跑**：`SharedPreferences` 在
 * JVM 上是 `Stub!` 异常，把配置逻辑和它绑死，这一层就永远没法测 ——
 * 而"secret 有没有被打进日志""换学校会不会串表"恰恰是值得测的。
 */
interface KeyValueStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String?)
    fun remove(key: String)
}

/** 生产实现的壳。逻辑全在 [FeishuConfig]，这里只做转发。 */
class SharedPrefsStore(private val prefs: SharedPreferences) : KeyValueStore {
    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putString(key: String, value: String?) {
        if (value == null) prefs.edit().remove(key).apply() else prefs.edit().putString(key, value).apply()
    }

    override fun remove(key: String) = prefs.edit().remove(key).apply()
}

/**
 * 飞书自建应用的凭证。**全校只有一个**，不按学校分。
 *
 * 为什么不分：一张多维表格是"一个学期一张"，但应用是"一个学校一个"，
 * 换表不该让用户重填一遍 App Secret。表的位置按学校分，见 [FeishuBinding]。
 */
data class FeishuCredentials(val appId: String, val appSecret: String) {

    val complete: Boolean get() = appId.isNotBlank() && appSecret.isNotBlank()

    /**
     * 打码后的 secret，给界面回显用。
     *
     * 这条 `toString` 是刻意的：这个类会进 `data class` 的自动打印、进日志、
     * 进崩溃栈。不覆盖的话一次 `Log.d(..., "$credentials")` 就把 secret 写进
     * logcat 了 —— 而 logcat 在某些机型上任何 App 都能读。
     */
    val maskedSecret: String get() = FeishuLink.mask(appSecret)

    override fun toString(): String =
        "FeishuCredentials(appId=${FeishuLink.mask(appId)}, appSecret=$maskedSecret)"
}

/** 某所学校绑定的那一张多维表格。 */
data class FeishuBinding(
    val target: FeishuTarget,
    /** 用户当时粘进来的原文，回显在设置页里，方便他确认绑的是哪张。 */
    val linkText: String = "",
    val boundAt: Long = 0L
)

/**
 * `tenant_access_token` 的缓存。
 *
 * 有效期 2 小时，**提前 5 分钟**就认为过期：刚拿到就过期的话，
 * 紧接着的写请求会在 401 上失败一次，然后重试又白等一轮退避。
 */
data class FeishuToken(val value: String, val expireAtMs: Long) {

    fun usableAt(nowMs: Long): Boolean =
        value.isNotBlank() && expireAtMs - nowMs > MARGIN_MS

    override fun toString(): String = "FeishuToken(${FeishuLink.mask(value)})"

    companion object {
        const val MARGIN_MS = 5 * 60_000L
    }
}

/**
 * 凭证 / 绑定 / token 的存取。
 *
 * 全部落在**私有** `SharedPreferences`（`MODE_PRIVATE`）里：
 * - 代码里没有默认 secret，用户自己填，不进 git，打不出 APK 就能反编译出来
 * - 换手机或重置 secret 走飞书后台，App 这边什么都不用改
 *
 * 为什么 token 也落盘：`tenant_access_token` 是两小时有效的，冷启动一次就重取
 * 一次的话，一天开十几回 App 就是要十几次无效请求，还得排队等。
 */
class FeishuConfig(private val store: KeyValueStore) {

    // ---------------------------------------------------------------- 凭证

    /** 只有两段都填全才返回 —— 半截凭证拿去请求只会得到 401，不如当没配。 */
    fun credentials(): FeishuCredentials? {
        val id = store.getString(KEY_APP_ID)?.trim().orEmpty()
        val secret = store.getString(KEY_APP_SECRET)?.trim().orEmpty()
        if (id.isEmpty() || secret.isEmpty()) return null
        return FeishuCredentials(id, secret)
    }

    fun saveCredentials(credentials: FeishuCredentials) {
        store.putString(KEY_APP_ID, credentials.appId.trim())
        store.putString(KEY_APP_SECRET, credentials.appSecret.trim())
        // 换了凭证，旧的 token 一定失效了（或者属于另一个应用），必须清掉
        clearToken()
    }

    fun clearCredentials() {
        store.remove(KEY_APP_ID)
        store.remove(KEY_APP_SECRET)
        clearToken()
    }

    // ---------------------------------------------------------------- 表

    fun bindingOf(schoolId: String): FeishuBinding? {
        if (schoolId.isBlank()) return null
        val appToken = store.getString(keyOf(schoolId, SUFFIX_APP_TOKEN))?.trim().orEmpty()
        val tableId = store.getString(keyOf(schoolId, SUFFIX_TABLE_ID))?.trim().orEmpty()
        if (appToken.isEmpty() || tableId.isEmpty()) return null
        return FeishuBinding(
            target = FeishuTarget(appToken, tableId),
            linkText = store.getString(keyOf(schoolId, SUFFIX_LINK))?.trim().orEmpty(),
            boundAt = store.getString(keyOf(schoolId, SUFFIX_BOUND_AT))?.toLongOrNull() ?: 0L
        )
    }

    fun saveBinding(schoolId: String, target: FeishuTarget, linkText: String = "") {
        if (schoolId.isBlank()) return
        store.putString(keyOf(schoolId, SUFFIX_APP_TOKEN), target.appToken)
        store.putString(keyOf(schoolId, SUFFIX_TABLE_ID), target.tableId)
        store.putString(keyOf(schoolId, SUFFIX_LINK), linkText.trim())
        store.putString(keyOf(schoolId, SUFFIX_BOUND_AT), System.currentTimeMillis().toString())
        // 换表了，行号缓存全部作废 —— 留着会把新学期第 15 周写到上学期那行上
        clearToken()
    }

    fun clearBinding(schoolId: String) {
        if (schoolId.isBlank()) return
        store.remove(keyOf(schoolId, SUFFIX_APP_TOKEN))
        store.remove(keyOf(schoolId, SUFFIX_TABLE_ID))
        store.remove(keyOf(schoolId, SUFFIX_LINK))
        store.remove(keyOf(schoolId, SUFFIX_BOUND_AT))
    }

    /** 能不能开始同步：凭证齐 + 这所学校绑了表。 */
    fun readyFor(schoolId: String): Boolean =
        credentials() != null && bindingOf(schoolId) != null

    // ---------------------------------------------------------------- token

    fun token(nowMs: Long = System.currentTimeMillis()): FeishuToken? {
        val value = store.getString(KEY_TOKEN)?.trim().orEmpty()
        if (value.isEmpty()) return null
        val expireAt = store.getString(KEY_TOKEN_EXPIRE)?.toLongOrNull() ?: return null
        val token = FeishuToken(value, expireAt)
        return if (token.usableAt(nowMs)) token else null
    }

    fun saveToken(value: String, expireAtMs: Long) {
        store.putString(KEY_TOKEN, value.trim())
        store.putString(KEY_TOKEN_EXPIRE, expireAtMs.toString())
    }

    fun clearToken() {
        store.remove(KEY_TOKEN)
        store.remove(KEY_TOKEN_EXPIRE)
    }

    // ---------------------------------------------------------------- 上次同步

    /** 上次同步成功的时间戳，0 表示从来没成功过。头部那行小字用它。 */
    fun lastSyncAt(): Long =
        store.getString(KEY_LAST_SYNC)?.toLongOrNull() ?: 0L

    fun saveLastSyncAt(ms: Long) {
        store.putString(KEY_LAST_SYNC, ms.toString())
    }

    companion object {
        /** 和 `TestAppPrefs` 分开一个文件：那个文件是"测试 App 选择"，会被整体清掉。 */
        const val PREFS_NAME = "feishu_prefs"

        private const val KEY_APP_ID = "feishu.appId"
        private const val KEY_APP_SECRET = "feishu.appSecret"
        private const val KEY_TOKEN = "feishu.token"
        private const val KEY_TOKEN_EXPIRE = "feishu.token.expireAt"
        private const val KEY_LAST_SYNC = "feishu.lastSyncAt"

        private const val SUFFIX_APP_TOKEN = "appToken"
        private const val SUFFIX_TABLE_ID = "tableId"
        private const val SUFFIX_LINK = "link"
        private const val SUFFIX_BOUND_AT = "boundAt"

        private fun keyOf(schoolId: String, suffix: String): String =
            "feishu.school.$schoolId.$suffix"

        /**
         * 校验用户填的凭证，返回 null 表示可以保存。
         *
         * 只挡「明显不完整」的情况，**不**校验 `cli_` 前缀：万一飞书以后换了
         * App ID 的格式，硬校验就等于把这个功能锁死了。前缀只在界面上当提示。
         */
        fun validate(appId: String?, appSecret: String?): String? {
            val id = appId?.trim().orEmpty()
            val secret = appSecret?.trim().orEmpty()
            if (id.isEmpty()) return "App ID 不能为空"
            if (id.length < 6) return "App ID 太短了，检查是不是粘少了一段"
            if (secret.isEmpty()) return "App Secret 不能为空"
            if (secret.length < 8) return "App Secret 太短了，检查是不是粘少了一段"
            return null
        }

        /** 非阻断的提示：填得不像飞书 App ID 时提醒一句，但不挡保存。 */
        fun hintOf(appId: String?): String? {
            val id = appId?.trim().orEmpty()
            if (id.isEmpty() || id.startsWith("cli_")) return null
            return "飞书的 App ID 一般以 cli_ 开头，确认一下别填成了企业 ID"
        }

        /** 界面回显用：`basc****XY`。 */
        fun maskToken(token: String?): String = FeishuLink.mask(token)
    }
}
