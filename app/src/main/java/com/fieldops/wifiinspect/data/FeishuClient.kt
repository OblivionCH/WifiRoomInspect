package com.fieldops.wifiinspect.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject

/**
 * 飞书接口的一次失败。
 *
 * 为什么要分 [Kind] 而不是只抛一句话：不同的失败**该做的事完全不同** ——
 * 网络断了要等、凭证错了要重填、没加协作者要去飞书点一下、列被删了要重建。
 * 全都揉成「同步失败」的话，用户只能挨个猜。
 */
class FeishuException(
    val kind: Kind,
    val code: Int? = null,
    override val message: String
) : Exception(message) {

    enum class Kind {
        /** 网不通、DNS 挂了、超时。换网络或者等一会儿可能就好了。 */
        NETWORK,

        /** App ID / Secret 不对，或者应用没发布。 */
        AUTH,

        /** 凭证是好的，但这个应用**碰不到这张表**（没被加成协作者 / 没开 bitable 权限）。 */
        PERMISSION,

        /** 表结构对不上：列被删了、field_id 变了、列名重复。 */
        STRUCTURE,

        /** 触发限流。 */
        RATE_LIMIT,

        /** 飞书 5xx。 */
        SERVER,

        UNKNOWN
    }

    /** 重试有意义吗。权限和数据问题重试一百次也还是失败。 */
    val retryable: Boolean
        get() = kind == Kind.NETWORK || kind == Kind.SERVER || kind == Kind.RATE_LIMIT
}

/**
 * 飞书表里的一列。[type] 是开放平台的数值，见 [FeishuFieldType]。
 *
 * [primary] 是**主键列**（表里最左边那个）。飞书要求主键非空且唯一，
 * 新建多维表格时它默认叫「文本」而不叫「教学周」—— 不知道这件事的话，
 * 第一行能建、第二行就报"主键重复"，或者干脆被拒。
 */
data class FeishuField(
    val id: String,
    val name: String,
    val type: Int,
    val primary: Boolean = false
)

/**
 * 知识库（wiki）里一个节点的信息，只取我们关心的两样。
 *
 * 知识库里的多维表格，链接是 `/wiki/<节点 token>?table=tbl…` —— 节点 token 不是
 * app_token，拿它直接调 Bitable 接口会报 `app_token is invalid`。要调
 * `wiki/v2/spaces/get_node` 换出 [objToken]（`obj_type == "bitable"` 时它就是 app_token）。
 */
data class FeishuWikiNode(val objToken: String, val objType: String)

/**
 * 唯一碰网络的一层。**别的文件不许直接开 HTTP** —— 让所有请求走同一个地方，
 * 才谈得上统一超时、统一错误映射、统一"网不通时换一条链路再试"。
 *
 * 不复用 `NetProbe` 那套：那套是刻意绑到教室 WiFi 上的，用来测"这个班的网好不好"。
 * 同步刚好相反 —— 教室 WiFi 上不去公网的时候，飞书还得能写进去，
 * 否则最需要上报的那一周恰恰同步不了。所以这里先走系统默认网络，
 * 失败再换一条已验证能上网的链路（通常是流量）。
 */
class FeishuClient(
    private val context: Context? = null,
    /**
     * 接口根地址。**只给单测用**：指向本机起的假飞书服务器，
     * 好让"补列 → 找行 → 建/改"这条链路能在 JVM 上真跑一遍。
     *
     * 生产调用永远不传这个参数（走官方域名）。
     */
    private val baseUrl: String = DEFAULT_BASE
) {

    private val base = baseUrl

    // ---------------------------------------------------------------- 凭证

    /**
     * 换 `tenant_access_token`。返回的时间戳已经算好有效期（通常 2 小时）。
     *
     * 这个接口的响应**不在 `data` 里**，`tenant_access_token` 和 `expire` 直接在
     * 顶层 —— 和后面几个接口不一样，别照着 `data.` 去取。
     */
    fun fetchToken(credentials: FeishuCredentials): FeishuToken {
        val body = JSONObject()
            .put("app_id", credentials.appId)
            .put("app_secret", credentials.appSecret)
        val json = call("POST", "/open-apis/auth/v3/tenant_access_token/internal", null, body)
        val token = json.optString("tenant_access_token").trim()
        if (token.isEmpty()) {
            throw FeishuException(
                FeishuException.Kind.AUTH,
                json.optInt("code", -1),
                "飞书没有返回 access token，检查 App ID / App Secret"
            )
        }
        val expireSeconds = json.optLong("expire", 7200L).coerceAtLeast(60L)
        return FeishuToken(token, System.currentTimeMillis() + expireSeconds * 1000L)
    }

    // ---------------------------------------------------------------- 知识库节点

    /**
     * 把知识库节点 token 换成真正的云文档 token。
     *
     * 只给「表建在知识库里」的链接用（见 [FeishuLinkResult.Wiki]）。返回里
     * [FeishuWikiNode.objType] 必须再验一次是不是 `bitable` —— 知识库节点也可能是
     * 文档 / 表格 / 思维导图，只是链接长得一模一样。
     */
    fun getWikiNode(token: String, nodeToken: String): FeishuWikiNode {
        val path = "/open-apis/wiki/v2/spaces/get_node?token=" + encode(nodeToken)
        val json = call("GET", path, token, null)
        val node = json.optJSONObject("data")?.optJSONObject("node")
            ?: throw FeishuException(
                FeishuException.Kind.UNKNOWN,
                null,
                "飞书没有返回知识库节点信息，检查链接是不是这张表的"
            )
        return FeishuWikiNode(
            objToken = node.optString("obj_token").trim(),
            objType = node.optString("obj_type").trim()
        )
    }

    // ---------------------------------------------------------------- 列

    /** 列出表里现有的列。字段多于一页（100）时会自动翻页。 */
    fun listFields(token: String, target: FeishuTarget): List<FeishuField> {
        val fields = ArrayList<FeishuField>()
        var pageToken: String? = null
        var guard = 0
        do {
            val query = StringBuilder("?page_size=100")
            pageToken?.let { query.append("&page_token=").append(it) }
            val json = call("GET", fieldsPath(target) + query, token, null)
            val data = json.optJSONObject("data") ?: JSONObject()
            val items = data.optJSONArray("items") ?: JSONArray()
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                val id = item.optString("field_id").trim()
                val name = item.optString("field_name").trim()
                if (id.isEmpty() || name.isEmpty()) continue
                fields += FeishuField(
                    id = id,
                    name = name,
                    type = item.optInt("type", 1),
                    primary = item.optBoolean("is_primary", false)
                )
            }
            val next = data.optString("page_token").trim()
            pageToken = if (data.optBoolean("has_more") && next.isNotEmpty()) next else null
            guard++
        } while (pageToken != null && guard < 20)
        return fields
    }

    /**
     * 建一列。
     *
     * 只在「这一列不存在」时调用（编排在 [FeishuSync]）。空表建不出来，
     * 已经存在的列重复建会报 `1254010`，这些都在错误映射里说清楚了。
     */
    fun createField(token: String, target: FeishuTarget, column: FeishuColumn): FeishuField {
        val body = JSONObject()
            .put("field_name", column.name)
            .put("type", column.type.code)
        val json = call("POST", fieldsPath(target), token, body)
        val field = json.optJSONObject("data")?.optJSONObject("field")
        return FeishuField(
            id = field?.optString("field_id")?.trim().orEmpty(),
            name = column.name,
            type = column.type.code
        )
    }

    /**
     * 给已存在的列改名。
     *
     * 只用于把 1.16.0 及以前按旧规则建出来的列名（手写班名 `17班`）改成带年级的
     * 新列名（`高三 17 班`）—— 原地改名复用 field_id，列里的值不丢。
     */
    fun renameField(
        token: String,
        target: FeishuTarget,
        fieldId: String,
        newName: String,
        type: FeishuFieldType
    ) {
        val body = JSONObject()
            .put("field_name", newName)
            .put("type", type.code)
        call("PUT", fieldsPath(target) + "/" + fieldId, token, body)
    }

    // ---------------------------------------------------------------- 记录

    /**
     * 找「教学周 = 第N周」那一行的 record_id，没有返回 null。
     *
     * 用 search 而不是 list：list 只给一页 100 条，一学期 20 行虽然够，
     * 但表里将来加了别的辅助表就会翻页，search 没这个问题。
     */
    fun findRecordId(
        token: String,
        target: FeishuTarget,
        weekColumn: String,
        weekTitle: String
    ): String? {
        val body = JSONObject()
            .put("automatic_fields", false)
            .put("field_names", JSONArray().put(weekColumn))
            .put(
                "filter",
                JSONObject()
                    .put("conjunction", "and")
                    .put(
                        "conditions",
                        JSONArray().put(
                            JSONObject()
                                .put("field_name", weekColumn)
                                .put("operator", "is")
                                .put("value", JSONArray().put(weekTitle))
                        )
                    )
            )
        val json = call("POST", recordsPath(target) + "/search?page_size=20", token, body)
        val items = json.optJSONObject("data")?.optJSONArray("items") ?: return null
        for (i in 0 until items.length()) {
            val id = items.optJSONObject(i)?.optString("record_id")?.trim().orEmpty()
            if (id.isNotEmpty()) return id
        }
        return null
    }

    /** 新建一行，返回 record_id（拿不到就返回空串，调用方当作"下次再找"）。 */
    fun createRecord(token: String, target: FeishuTarget, fields: Map<String, Any?>): String {
        val records = JSONArray().put(JSONObject().put("fields", toJson(fields)))
        val body = JSONObject().put("records", records)
        val json = call("POST", recordsPath(target) + "/batch_create", token, body)
        val items = json.optJSONObject("data")?.optJSONArray("records")
        return items?.optJSONObject(0)?.optString("record_id")?.trim().orEmpty()
    }

    /** 整行覆盖。`fields` 里没有的列**不会**被清空，所以每次都要给全量。 */
    fun updateRecord(
        token: String,
        target: FeishuTarget,
        recordId: String,
        fields: Map<String, Any?>
    ) {
        val records = JSONArray().put(
            JSONObject()
                .put("record_id", recordId)
                .put("fields", toJson(fields))
        )
        call("POST", recordsPath(target) + "/batch_update", token, JSONObject().put("records", records))
    }

    // ---------------------------------------------------------------- 内部

    /** 只给 query 里的 token 用。飞书 token 本形如 base62，这里是防手输时混进 `&` 之类。 */
    private fun encode(value: String): String =
        runCatching { java.net.URLEncoder.encode(value, "UTF-8") }.getOrDefault(value)

    private fun fieldsPath(target: FeishuTarget): String =
        "/open-apis/bitable/v1/apps/${target.appToken}/tables/${target.tableId}/fields"

    private fun recordsPath(target: FeishuTarget): String =
        "/open-apis/bitable/v1/apps/${target.appToken}/tables/${target.tableId}/records"

    /**
     * 值转 JSON。
     *
     * **null 直接跳过**（`JSONObject.put(k, null)` 在 org.json 里是"删掉这个键"，
     * 不是"写一个 null"）。文本格的空值用空字符串表达 —— 那才是"把这一格清空"。
     */
    private fun toJson(fields: Map<String, Any?>): JSONObject {
        val json = JSONObject()
        fields.forEach { (key, value) ->
            when (value) {
                null -> Unit
                is Int, is Long, is Double, is Boolean, is String -> json.put(key, value)
                else -> json.put(key, value.toString())
            }
        }
        return json
    }

    /**
     * 发一次请求，网络类失败自动换下一条链路。
     *
     * 换链路只对 [FeishuException.Kind.NETWORK] 生效：凭证错了换十条网络也一样错。
     */
    private fun call(
        method: String,
        path: String,
        token: String?,
        body: JSONObject?
    ): JSONObject {
        val url = URL(base + path)
        var last: FeishuException? = null
        for (network in candidateNetworks()) {
            try {
                return callOnce(network, url, method, path, token, body)
            } catch (e: FeishuException) {
                if (e.kind != FeishuException.Kind.NETWORK) throw e
                last = e
            }
        }
        throw last ?: FeishuException(FeishuException.Kind.NETWORK, null, "连不上飞书服务器")
    }

    private fun callOnce(
        network: Network?,
        url: URL,
        method: String,
        path: String,
        token: String?,
        body: JSONObject?
    ): JSONObject {
        val conn = try {
            (network?.openConnection(url) ?: url.openConnection()) as? HttpURLConnection
        } catch (e: IOException) {
            null
        } ?: throw FeishuException(
            FeishuException.Kind.NETWORK,
            null,
            "连不上飞书服务器（$path）"
        )

        try {
            conn.requestMethod = method
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            // 用户改了网络设置（换 WiFi、开飞行模式）时别复用旧连接
            conn.setRequestProperty("Connection", "close")
            if (token != null) conn.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                conn.doOutput = true
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }

            val httpCode = conn.responseCode
            val stream = if (httpCode in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val json = runCatching { JSONObject(text) }.getOrNull()
                ?: throw mapHttp(httpCode, text)
            val code = json.optInt("code", 0)
            if (code != 0) throw mapCode(httpCode, code, json.optString("msg"))
            if (httpCode !in 200..299) throw mapHttp(httpCode, text)
            return json
        } catch (e: IOException) {
            throw FeishuException(
                FeishuException.Kind.NETWORK,
                null,
                "连不上飞书服务器：${e.message ?: "网络异常"}"
            )
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    /**
     * 可以尝试的网络，**默认网络排第一**。
     *
     * 第二段是关键：教室的 AP 往往连上了但出不去公网（认证页没通过、上联断了），
     * 这时候手机的流量是好的。不换链路的话，最该上报的那一周反而写不进飞书。
     */
    private fun candidateNetworks(): List<Network?> {
        val cm = context?.getSystemService(ConnectivityManager::class.java)
            ?: return listOf(null)
        val list = ArrayList<Network?>(2)
        @Suppress("DEPRECATION")
        val all = runCatching { cm.allNetworks.toList() }.getOrDefault(emptyList())

        fun usable(network: Network): Boolean {
            val caps = cm.getNetworkCapabilities(network) ?: return false
            return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }

        cm.activeNetwork?.let { if (usable(it)) list += it }
        all.asSequence()
            .filter { it != cm.activeNetwork && usable(it) }
            // 手机流量优先于"另一张 WiFi"：校园网彼此之间往往也不通，
            // 但流量一定能出去
            .sortedByDescending { net ->
                val caps = cm.getNetworkCapabilities(net)
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
            }
            .forEach { list += it }

        if (list.isEmpty()) list += null
        return list
    }

    private fun mapHttp(httpCode: Int, body: String): FeishuException {
        val kind = when {
            httpCode == 401 -> FeishuException.Kind.AUTH
            httpCode == 403 -> FeishuException.Kind.PERMISSION
            httpCode == 429 -> FeishuException.Kind.RATE_LIMIT
            httpCode >= 500 -> FeishuException.Kind.SERVER
            else -> FeishuException.Kind.UNKNOWN
        }
        val text = when (kind) {
            FeishuException.Kind.AUTH -> "飞书凭证无效或已过期，重新填 App ID / App Secret"
            FeishuException.Kind.PERMISSION ->
                "应用没有这张表的权限。请在飞书里把应用加成协作者：表右上角 ⋯ → 更多 → 添加文档应用"
            FeishuException.Kind.RATE_LIMIT -> "飞书接口限流，稍后自动重试"
            FeishuException.Kind.SERVER -> "飞书服务器出错（HTTP $httpCode），稍后重试"
            else -> "飞书返回 HTTP $httpCode：${body.take(120)}"
        }
        return FeishuException(kind, httpCode, text)
    }

    /**
     * 把飞书的 `code` 翻成人话。
     *
     * 这几个码是**只在真机上才看得到**的坑：`91403` / `99991672` 是"应用没被加成
     * 协作者"，`1254009` 是"列被删了重建、field_id 变了"。不翻译的话，
     * 用户看到的是一串数字，搜也搜不到，只能来问。
     */
    private fun mapCode(httpCode: Int, code: Int, msg: String): FeishuException {
        val cleanMsg = msg.trim().ifEmpty { "（无说明）" }
        val kind = when (code) {
            // token 失效 / 应用不存在 / token 属于别的应用
            99991661, 99991663, 99991664, 99991668 -> FeishuException.Kind.AUTH
            // 应用未开通 bitable 权限 / 不是这张表的协作者
            99991672, 91403 -> FeishuException.Kind.PERMISSION
            // 知识库节点读不到（不是成员 / 没有节点阅读权限）
            131006 -> FeishuException.Kind.PERMISSION
            // WrongFieldId / 字段不存在 / 字段名重复 / 字段名不存在
            // （1254045 也会在写记录时 fields 用了 field_id 而不是列名时冒出来）
            1254009, 1254010, 1254045, 1254046 -> FeishuException.Kind.STRUCTURE
            99991400 -> FeishuException.Kind.RATE_LIMIT
            // 兜底必须参考 HTTP 状态：飞书 5xx 的响应体里**也**带 code，
            // 如果只看 code 就会归到 UNKNOWN，而 UNKNOWN 不重试 ——
            // 明明是一条"等两秒就好了"的失败，却被当成"别再试了"
            else -> when {
                httpCode >= 500 -> FeishuException.Kind.SERVER
                httpCode == 401 -> FeishuException.Kind.AUTH
                httpCode == 403 -> FeishuException.Kind.PERMISSION
                httpCode == 429 -> FeishuException.Kind.RATE_LIMIT
                else -> FeishuException.Kind.UNKNOWN
            }
        }
        val text = when (kind) {
            FeishuException.Kind.AUTH -> "飞书凭证无效或已过期（$code），重新填 App ID / App Secret"
            FeishuException.Kind.PERMISSION ->
                "应用没有这张表的权限（$code）。请在飞书里把应用加成协作者：" +
                    "表右上角 ⋯ → 更多 → 添加文档应用"
            FeishuException.Kind.STRUCTURE ->
                if (code == 1254045) {
                    "表里找不到这个列名（1254045）：$cleanMsg。可能是刚在飞书里改了列名或删了列 —— " +
                        "再同步一次，App 会自动补建列"
                } else {
                    "表结构对不上（$code）：$cleanMsg。同步会自动重建列，反复失败就检查表里是不是手工删了列"
                }
            FeishuException.Kind.RATE_LIMIT -> "飞书接口限流（$code），稍后自动重试"
            FeishuException.Kind.SERVER -> "飞书服务器出错（HTTP $httpCode）"
            FeishuException.Kind.NETWORK -> "连不上飞书服务器"
            FeishuException.Kind.UNKNOWN -> "飞书返回 $code：$cleanMsg"
        }
        return FeishuException(kind, code, text)
    }

    companion object {
        private const val DEFAULT_BASE = "https://open.feishu.cn"
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS = 20_000
    }
}
