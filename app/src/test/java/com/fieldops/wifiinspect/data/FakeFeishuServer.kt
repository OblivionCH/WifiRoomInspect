package com.fieldops.wifiinspect.data

import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import org.json.JSONArray
import org.json.JSONObject

/**
 * 一个只活在一次单测里的**假飞书**。
 *
 * 为什么要它：`FeishuClient` 和 `FeishuSync` 里真正容易错的东西不是"字符串怎么拼"，
 * 而是**发给飞书的报文长什么样** —— 路径对不对、`Authorization` 有没有带、
 * `records[0].fields` 是不是按 `field_id` 写、分页的 `page_token` 接不接得上。
 * 这些错了本机看不出来，到真机上是"同步失败"四个字，还得拿抓包工具去猜。
 *
 * 所以起一个真的 HTTP 服务端（只用 `java.net.ServerSocket`，不引依赖 ——
 * `com.sun.net.httpserver` 在 Android 的单元测试 classpath 里看不到），
 * 让客户端**真发请求**，再断言它收到了什么。这比把 client mock 掉有效得多：
 * mock 掉的话，"客户端到底发了什么"恰恰被 mock 掉了。
 *
 * 用 `http://` 而不是 `https://`：本地起 TLS 要证书，而这里要验的是报文形状，不是加密。
 * 客户端那边固定发 `Connection: close`，所以一个连接只处理一个请求，不用写 keep-alive。
 */
internal class FakeFeishuServer {

    data class Request(
        val method: String,
        val path: String,
        val query: String,
        val body: String,
        val auth: String?
    ) {
        fun json(): JSONObject = if (body.isBlank()) JSONObject() else JSONObject(body)
    }

    data class FieldSpec(val name: String, val type: Int, val primary: Boolean = false)

    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private var worker: Thread? = null

    @Volatile
    private var running = true

    /** 收到的全部请求，按到达顺序。 */
    val requests = mutableListOf<Request>()

    /** 表里现有的列：定义 + field_id。 */
    val fields = mutableListOf<Pair<FieldSpec, String>>()

    /** record_id → (field_id → 值)。 */
    val records = LinkedHashMap<String, MutableMap<String, Any?>>()

    var token = "t-fake-token"
    var tokenExpireSeconds = 7200L

    /** 列清单每页多少条，用来验分页。 */
    var fieldsPageSize = 100

    /** 非空时所有业务接口都返回这个错误码（用来验错误映射）。 */
    var businessError: Pair<Int, String>? = null

    /** 非 200 时模拟 HTTP 层错误。 */
    var httpStatus = 200

    /** 知识库节点表：node_token → (obj_token, obj_type)。 */
    val wikiNodes = mutableMapOf<String, Pair<String, String>>()

    /** 非空时知识库节点接口只返回这个错误码（不干扰 Bitable 接口）。 */
    var wikiNodeError: Pair<Int, String>? = null

    private var seq = 0

    val baseUrl: String get() = "http://127.0.0.1:${socket.localPort}"

    fun start(): FakeFeishuServer {
        worker = Thread({
            while (running) {
                val client = try {
                    socket.accept()
                } catch (e: IOException) {
                    break
                }
                try {
                    serve(client)
                } catch (e: Exception) {
                    // 单个请求出错不影响后面的：这里要的是"服务在"，不是"永不失败"
                } finally {
                    runCatching { client.close() }
                }
            }
        }, "fake-feishu").apply {
            isDaemon = true
            start()
        }
        return this
    }

    fun stop() {
        running = false
        runCatching { socket.close() }
        worker?.join(1_000)
    }

    /** 预置一列（模拟用户已经在飞书里建好的表）。 */
    fun addField(name: String, type: Int, primary: Boolean = false): String {
        val id = "fld${++seq}"
        fields += FieldSpec(name, type, primary) to id
        return id
    }

    fun fieldIdOf(name: String): String? = fields.firstOrNull { it.first.name == name }?.second

    fun requestsTo(fragment: String): List<Request> = requests.filter { it.path.contains(fragment) }

    // ---------------------------------------------------------------- 传输

    private fun serve(client: Socket) {
        val input = client.getInputStream().buffered()

        val requestLine = readLine(input) ?: return
        val parts = requestLine.split(' ')
        val method = parts.getOrNull(0) ?: "GET"
        val target = parts.getOrNull(1) ?: "/"

        var contentLength = 0
        var auth: String? = null
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            val split = line.indexOf(':')
            if (split <= 0) continue
            when (line.substring(0, split).trim().lowercase()) {
                "content-length" -> contentLength = line.substring(split + 1).trim().toIntOrNull() ?: 0
                "authorization" -> auth = line.substring(split + 1).trim()
            }
        }

        val bodyBytes = ByteArray(contentLength)
        var read = 0
        while (read < contentLength) {
            val n = input.read(bodyBytes, read, contentLength - read)
            if (n < 0) break
            read += n
        }
        val request = Request(
            method = method,
            path = target.substringBefore('?'),
            query = target.substringAfter('?', ""),
            body = String(bodyBytes, 0, read, Charsets.UTF_8),
            auth = auth
        )
        synchronized(this) { requests += request }

        val (status, json) = synchronized(this) { route(request) }
        val payload = json.toString().toByteArray(Charsets.UTF_8)
        val head = buildString {
            append("HTTP/1.1 ").append(status).append(" X\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ").append(payload.size).append("\r\n")
            append("Connection: close\r\n\r\n")
        }
        val out = client.getOutputStream()
        out.write(head.toByteArray(Charsets.ISO_8859_1))
        out.write(payload)
        out.flush()
    }

    private fun readLine(input: InputStream): String? {
        val buffer = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return if (buffer.isEmpty()) null else buffer.toString()
            if (b == '\n'.code) return buffer.toString().trimEnd('\r')
            buffer.append(b.toChar())
        }
    }

    // ---------------------------------------------------------------- 路由

    private fun route(request: Request): Pair<Int, JSONObject> {
        // 错误注入放在最前面：真实飞书在凭证错的时候也是 HTTP 200 + 业务错误码，
        // 所以 token 接口同样要能被"打错"
        if (httpStatus != 200) {
            return httpStatus to JSONObject().put("code", httpStatus).put("msg", "http error")
        }
        businessError?.let { (code, message) ->
            return 200 to JSONObject().put("code", code).put("msg", message)
        }

        if (request.path.endsWith("/tenant_access_token/internal")) {
            return 200 to JSONObject()
                .put("code", 0)
                .put("msg", "ok")
                .put("tenant_access_token", token)
                .put("expire", tokenExpireSeconds)
        }

        return when {
            request.path.endsWith("/fields") && request.method == "GET" -> fieldsPage(request)
            request.path.endsWith("/fields") && request.method == "POST" -> createField(request)
            request.path.contains("/fields/") && request.method == "PUT" -> renameField(request)
            request.path.endsWith("/records/search") -> search(request)
            request.path.endsWith("/records/batch_create") -> batchCreate(request)
            request.path.endsWith("/records/batch_update") -> batchUpdate(request)
            request.path.endsWith("/spaces/get_node") -> wikiNode(request)
            else -> 200 to JSONObject()
                .put("code", 1254004)
                .put("msg", "unknown path ${request.method} ${request.path}")
        }
    }

    private fun wikiNode(request: Request): Pair<Int, JSONObject> {
        wikiNodeError?.let { (code, msg) ->
            return 200 to JSONObject().put("code", code).put("msg", msg)
        }
        val token = request.query.substringAfter("token=", "").substringBefore("&")
        val hit = wikiNodes[token]
            ?: return 200 to JSONObject().put("code", 131005).put("msg", "node not found")
        return 200 to JSONObject().put("code", 0).put(
            "data",
            JSONObject().put(
                "node",
                JSONObject()
                    .put("node_token", token)
                    .put("obj_token", hit.first)
                    .put("obj_type", hit.second)
            )
        )
    }

    private fun fieldsPage(request: Request): Pair<Int, JSONObject> {
        val offset = request.query.substringAfter("page_token=", "")
            .substringBefore("&")
            .toIntOrNull() ?: 0
        val end = minOf(offset + fieldsPageSize, fields.size)
        val items = JSONArray()
        for (i in offset until end) {
            val (spec, id) = fields[i]
            items.put(
                JSONObject()
                    .put("field_id", id)
                    .put("field_name", spec.name)
                    .put("type", spec.type)
                    .put("is_primary", spec.primary)
            )
        }
        val data = JSONObject().put("items", items).put("has_more", end < fields.size)
        if (end < fields.size) data.put("page_token", end.toString())
        return 200 to JSONObject().put("code", 0).put("data", data)
    }

    private fun createField(request: Request): Pair<Int, JSONObject> {
        val json = request.json()
        val name = json.optString("field_name")
        if (fields.any { it.first.name == name }) {
            return 200 to JSONObject().put("code", 1254010).put("msg", "FieldNameDuplicated")
        }
        val type = json.optInt("type", 1)
        val id = addField(name, type)
        return 200 to JSONObject().put("code", 0).put(
            "data",
            JSONObject().put(
                "field",
                JSONObject().put("field_id", id).put("field_name", name).put("type", type)
            )
        )
    }

    private fun search(request: Request): Pair<Int, JSONObject> {
        val condition = request.json().optJSONObject("filter")
            ?.optJSONArray("conditions")
            ?.optJSONObject(0)
        val fieldName = condition?.optString("field_name").orEmpty()
        val wanted = condition?.optJSONArray("value")?.optString(0).orEmpty()
        // 写记录用的是**列名**（飞书只认列名），所以假飞书里 records 的 key 也是列名
        val exists = fields.any { it.first.name == fieldName }

        val items = JSONArray()
        if (exists && wanted.isNotEmpty()) {
            records.forEach { (recordId, values) ->
                if (values[fieldName]?.toString() == wanted) {
                    items.put(JSONObject().put("record_id", recordId).put("fields", JSONObject()))
                }
            }
        }
        return 200 to JSONObject().put("code", 0)
            .put("data", JSONObject().put("items", items).put("has_more", false))
    }

    /** 更新列（改名）。只支持改 field_name / type，路径末尾是 field_id。 */
    private fun renameField(request: Request): Pair<Int, JSONObject> {
        val id = request.path.substringAfterLast('/')
        val json = request.json()
        val index = fields.indexOfFirst { it.second == id }
        if (index < 0) return 200 to JSONObject().put("code", 1254044).put("msg", "FieldNotFound")
        val (spec, _) = fields[index]
        val newName = json.optString("field_name").ifEmpty { spec.name }
        val newType = json.optInt("type", spec.type)
        fields[index] = FieldSpec(newName, newType, spec.primary) to id
        return 200 to JSONObject().put("code", 0).put(
            "data",
            JSONObject().put(
                "field",
                JSONObject().put("field_id", id).put("field_name", newName).put("type", newType)
            )
        )
    }

    /**
     * 写记录（batch_create / batch_update）的 fields key 只认**列名**。
     * 用 field_id 或不存在的列名，真飞书会报 1254045 FieldNameNotFound ——
     * 假飞书也按这条规则校验，否则单测里传 field_id 能过、真机才炸。
     */
    private fun unknownFieldOf(records: JSONArray): String? {
        for (i in 0 until records.length()) {
            val json = records.optJSONObject(i)?.optJSONObject("fields") ?: continue
            val keys = json.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                if (fields.none { it.first.name == key }) return key
            }
        }
        return null
    }

    private fun batchCreate(request: Request): Pair<Int, JSONObject> {
        val array = request.json().optJSONArray("records") ?: JSONArray()
        unknownFieldOf(array)?.let {
            return 200 to JSONObject().put("code", 1254045).put("msg", "FieldNameNotFound")
        }
        val out = JSONArray()
        for (i in 0 until array.length()) {
            val fieldsJson = array.optJSONObject(i)?.optJSONObject("fields") ?: JSONObject()
            val id = "rec${++seq}"
            records[id] = fieldsJson.toMap()
            out.put(JSONObject().put("record_id", id))
        }
        return 200 to JSONObject().put("code", 0)
            .put("data", JSONObject().put("records", out))
    }

    private fun batchUpdate(request: Request): Pair<Int, JSONObject> {
        val array = request.json().optJSONArray("records") ?: JSONArray()
        unknownFieldOf(array)?.let {
            return 200 to JSONObject().put("code", 1254045).put("msg", "FieldNameNotFound")
        }
        val out = JSONArray()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val id = item.optString("record_id")
            val existing = records[id]
                ?: return 200 to JSONObject().put("code", 1254004).put("msg", "RecordNotFound")
            item.optJSONObject("fields")?.toMap()?.forEach { (key, value) -> existing[key] = value }
            out.put(JSONObject().put("record_id", id))
        }
        return 200 to JSONObject().put("code", 0)
            .put("data", JSONObject().put("records", out))
    }

    private fun JSONObject.toMap(): MutableMap<String, Any?> {
        val map = LinkedHashMap<String, Any?>()
        keys().forEach { key -> map[key] = opt(key) }
        return map
    }
}
