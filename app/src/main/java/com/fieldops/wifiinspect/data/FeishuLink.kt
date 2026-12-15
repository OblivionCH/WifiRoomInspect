package com.fieldops.wifiinspect.data

/**
 * 一张飞书多维表格的定位：应用 token + 数据表 ID。
 *
 * 两者必须成对出现 —— 一个多维表格（base）里可以有十几张数据表（table），
 * 只给 `app_token` 不知道该写哪一张。
 *
 * [toString] 故意不返回原始 token：这个类会进日志、进崩溃上报、进
 * `message` 弹给用户看，整条 token 打出去等于把表的位置公开了。
 */
data class FeishuTarget(
    val appToken: String,
    val tableId: String
) {
    /** 缓存 / 比较用的键。同一张表必须算出同一个字符串。 */
    val key: String get() = "$appToken/$tableId"

    /** 给人看的短标识，日志和错误提示里用它。 */
    val shortLabel: String get() = "${FeishuLink.mask(appToken)}…${FeishuLink.mask(tableId)}"

    override fun toString(): String = "FeishuTarget($shortLabel)"
}

/** [FeishuLink.parse] 的结果。 */
sealed interface FeishuLinkResult {
    data class Ok(val target: FeishuTarget) : FeishuLinkResult

    /**
     * 知识库（wiki）里的多维表格。
     *
     * URL 长这样：`https://xxx.feishu.cn/wiki/GINQweDDRieb…?table=tblJkMHTFpZ…`
     * —— 它在飞书里是一张正常的表（也能打开、也能加协作者、也能编辑），但
     * **`/wiki/` 后面那段是知识库节点 token，不是 app_token**，直接拿去调
     * Bitable 接口会报 `app_token is invalid`。
     *
     * 要换：`GET /open-apis/wiki/v2/spaces/get_node?token=<节点 token>` 返回
     * `node.obj_token`（当 `obj_type == "bitable"` 时就是 app_token）。
     * 换这一下要联网、要凭证，所以解析阶段只拆 token，换留给 [FeishuSync]。
     */
    data class Wiki(val nodeToken: String, val tableId: String) : FeishuLinkResult

    /**
     * 解析失败。[reason] 是**直接弹给用户看**的中文句子，必须能指导下一步动作，
     * 不能是「格式错误」这种说了等于没说的话。
     */
    data class Invalid(val reason: String) : FeishuLinkResult
}

/**
 * 从「粘贴进来的那一坨」里认出多维表格。
 *
 * 只做字符串处理，不联网 —— 所以 wiki 链接在**这里**就要拒掉：
 * wiki 里的节点要先调 `wiki/v2/spaces/get_node` 换成 `obj_token` 才知道指向哪张表，
 * 那是网络层的活。让用户改粘一条 `/base/` 链接，比在这里埋一条异步路径便宜得多。
 *
 * 支持的输入：
 * - `https://xxx.feishu.cn/base/bascnXXXX?table=tblYYYY&view=vewZZZZ`
 * - 带 `#` 锚点、带多余 query、行尾有空格换行、从聊天里复制带前后说明文字
 * - 手输的 `bascnXXXX` + `tblYYYY` 两段（走 [of]）
 */
object FeishuLink {

    /** 飞书数据表 ID 的前缀。这个比 app_token 稳定，可以强制。 */
    private const val TABLE_ID_PREFIX = "tbl"

    private const val MIN_TOKEN_LEN = 6
    private const val MAX_TOKEN_LEN = 64

    /**
     * 解析整条链接。
     *
     * 失败时给的话术按「用户下一步该干什么」写，而不是按「代码哪一行没匹配上」写。
     */
    fun parse(raw: String?): FeishuLinkResult {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return FeishuLinkResult.Invalid("请把多维表格的链接粘进来")

        val lowered = text.lowercase()

        // 先按 URL 形状分类，再谈取 token —— 顺序反了会把 wiki 链接里的
        // `?table=` 错误地当成本表的表 ID（wiki 链接也带 table 参数）
        when {
            lowered.contains("/wiki/") -> {
                // 知识库里的多维表格。链接里的 table= 就是真 table_id，只差 app_token，
                // 所以要联网调一次 wiki/v2/spaces/get_node（见 [FeishuLinkResult.Wiki]）
                val afterWiki = text.substringAfter("/wiki/")
                val nodeToken = afterWiki
                    .substringBefore('?')
                    .substringBefore('#')
                    .substringBefore('/')
                    .trim()
                if (!isTokenLike(nodeToken)) {
                    return FeishuLinkResult.Invalid(
                        "知识库链接里 /wiki/ 后面那段标识不像飞书的节点 token，可能复制少了"
                    )
                }
                val tableId = queryParam(afterWiki, "table")
                    ?: return FeishuLinkResult.Invalid(
                        "这是知识库（wiki）链接，但里面缺 table=… 这一段，所以不知道写哪张数据表。" +
                            "请点开表里任意一个视图，再复制地址栏整条链接"
                    )
                if (!isTokenLike(tableId) || !tableId.startsWith(TABLE_ID_PREFIX)) {
                    return FeishuLinkResult.Invalid(
                        "知识库链接里 table=… 那一段应该以 tbl 开头，检查是不是复制错了"
                    )
                }
                return FeishuLinkResult.Wiki(nodeToken, tableId)
            }

            lowered.contains("/sheets/") -> return FeishuLinkResult.Invalid(
                "这是电子表格（sheet）链接，不是多维表格。飞书多维表格的地址栏里是 /base/"
            )

            lowered.contains("/docx/") || lowered.contains("/docs/") -> return FeishuLinkResult.Invalid(
                "这是文档链接，不是多维表格。请打开那张多维表格（/base/…）再复制链接"
            )

            !lowered.contains("/base/") -> return FeishuLinkResult.Invalid(
                "链接里没有 /base/，认不出是哪张多维表格。" +
                    "请在飞书里打开那张表，复制浏览器地址栏里的整条链接"
            )
        }

        val afterBase = text.substringAfter("/base/")
        val token = afterBase
            .substringBefore('?')
            .substringBefore('#')
            .substringBefore('/')
            .trim()

        if (!isTokenLike(token)) {
            return FeishuLinkResult.Invalid(
                "链接里的表标识（/base/ 后面那一段）不像飞书的 app_token，可能复制少了"
            )
        }

        val tableId = queryParam(afterBase, "table")
            ?: return FeishuLinkResult.Invalid(
                "链接里缺 table=… 这一段，所以不知道写哪张数据表。" +
                    "请点开表里任意一个视图，再复制地址栏整条链接"
            )

        return of(token, tableId)
    }

    /**
     * 手输两段。设置页给「链接粘不进来」留的后路（例如从手机飞书 App 里
     * 分享出来的链接不是 `/base/` 形状）。
     */
    fun of(appToken: String?, tableId: String?): FeishuLinkResult {
        val token = appToken?.trim().orEmpty()
        val table = tableId?.trim().orEmpty()

        if (token.isEmpty()) return FeishuLinkResult.Invalid("app_token 不能为空")
        if (table.isEmpty()) return FeishuLinkResult.Invalid("table_id 不能为空")

        if (!isTokenLike(token)) {
            return FeishuLinkResult.Invalid("app_token 应该是一串字母数字（形如 bascnXXXXXX）")
        }
        if (!isTokenLike(table)) {
            return FeishuLinkResult.Invalid("table_id 应该是一串字母数字（形如 tblXXXXXX）")
        }
        if (!table.startsWith(TABLE_ID_PREFIX)) {
            return FeishuLinkResult.Invalid("table_id 应以 tbl 开头，检查是不是把 app_token 填进来了")
        }
        return FeishuLinkResult.Ok(FeishuTarget(token, table))
    }

    /**
     * 把 token 打码成 `basc****XY`。
     *
     * 短于 6 位的直接全遮 —— 头尾一露就等于没遮。
     */
    fun mask(token: String?): String {
        val text = token?.trim().orEmpty()
        if (text.length <= 6) return "****"
        return text.take(4) + "****" + text.takeLast(2)
    }

    /** 只认字母数字和 `_` / `-`：飞书 token 是 URL 安全的 base62 变体，别的字符一定是粘错了。 */
    private fun isTokenLike(token: String): Boolean {
        if (token.length !in MIN_TOKEN_LEN..MAX_TOKEN_LEN) return false
        return token.all { it.isLetterOrDigit() || it == '_' || it == '-' }
    }

    /**
     * 从 `?a=1&table=tblXXX&b=2` 里取 query 值。
     *
     * 不引 `android.net.Uri`：这个文件要能在 JVM 单测里跑，
     * `Uri.parse` 在纯 JVM 上是 `Stub!` 异常。
     */
    private fun queryParam(afterBase: String, name: String): String? {
        val query = afterBase.substringAfter('?', "")
        if (query.isEmpty()) return null
        val hash = query.indexOf('#')
        val clean = if (hash >= 0) query.substring(0, hash) else query
        return clean.split('&')
            .asSequence()
            .map { it.split('=', limit = 2) }
            .firstOrNull { it.size == 2 && it[0].equals(name, ignoreCase = true) }
            ?.get(1)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }
}
