package com.fieldops.wifiinspect.data

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 客户端到底往飞书发了什么。
 *
 * 这一层以前完全没法验：要么真连飞书（要凭证、要联网、写脏真表），
 * 要么把 client mock 掉（而"它发了什么"恰好被 mock 掉了）。
 * 现在起一个本地 HTTP 服务器，让它**真发请求**，再断言收到的东西。
 *
 * 重点盯三件只在真机上才暴露的事：
 * 1. 路径和 query 拼对没有（`/records/search?page_size=20`、`?page_token=…`）
 * 2. 写记录用的是 **field_id** 还是列名（用列名的话，用户改列名就写失败）
 * 3. 飞书那些数字错误码有没有翻成人话
 */
class FeishuClientTest {

    private lateinit var fake: FakeFeishuServer
    private lateinit var client: FeishuClient

    private val target = FeishuTarget("bascnAbCdEf123", "tblXyZ789")
    private val credentials = FeishuCredentials("cli_a1b2c3d4e5f6", "s3cr3tValue0123456789")

    @Before
    fun setUp() {
        fake = FakeFeishuServer().start()
        client = FeishuClient(context = null, baseUrl = fake.baseUrl)
    }

    @After
    fun tearDown() {
        fake.stop()
    }

    // ---------------------------------------------------------------- 凭证

    @Test
    fun `换 token 的路径和请求体都对`() {
        val token = client.fetchToken(credentials)

        val request = fake.requestsTo("tenant_access_token").single()
        assertEquals("POST", request.method)
        assertEquals("t-fake-token", token.value)
        // 顶层字段，不在 data 里 —— 照着 data. 去取会拿到空串
        assertEquals("cli_a1b2c3d4e5f6", request.json().getString("app_id"))
        assertEquals("s3cr3tValue0123456789", request.json().getString("app_secret"))
        // 有效期换算成绝对时间
        val hours = (token.expireAtMs - System.currentTimeMillis()) / 3_600_000.0
        assertTrue("expire 应该换算成 2 小时后的时间戳，实际 $hours 小时", hours > 1.9)
    }

    @Test
    fun `凭证错了要说是凭证错了`() {
        fake.businessError = 99991663 to "Invalid access token"
        val error = runCatching { client.fetchToken(credentials) }.exceptionOrNull()
        assertTrue(error is FeishuException)
        assertEquals(FeishuException.Kind.AUTH, (error as FeishuException).kind)
        assertTrue(error.message.contains("App ID"))
    }

    // ---------------------------------------------------------------- 请求头

    @Test
    fun `业务接口都带 Bearer 和 JSON 头`() {
        client.listFields("t-abc", target)
        val request = fake.requestsTo("/fields").single()
        assertEquals("Bearer t-abc", request.auth)
        assertTrue(request.body.isEmpty())
        assertEquals("GET", request.method)
    }

    // ---------------------------------------------------------------- 列

    @Test
    fun `列清单会翻页`() {
        repeat(5) { fake.addField("列$it", 1) }
        fake.fieldsPageSize = 2

        val fields = client.listFields("t", target)

        assertEquals(5, fields.size)
        assertEquals("列4", fields.last().name)
        // 3 页：0 → 2 → 4
        assertEquals(3, fake.requestsTo("/fields").size)
        assertTrue(fake.requestsTo("/fields")[1].query.contains("page_token=2"))
    }

    @Test
    fun `主键列会被标出来`() {
        fake.addField("文本", 1, primary = true)
        fake.addField("完成数", 2)
        val fields = client.listFields("t", target)
        assertEquals(1, fields.count { it.primary })
        assertEquals("文本", fields.first { it.primary }.name)
    }

    @Test
    fun `建列发的是列名和类型码`() {
        val field = client.createField("t", target, FeishuColumn("完成数", FeishuFieldType.NUMBER))

        assertEquals("完成数", field.name)
        val body = fake.requestsTo("/fields").single().json()
        assertEquals("完成数", body.getString("field_name"))
        // 数字 = 2，日期 = 5，文本 = 1
        assertEquals(2, body.getInt("type"))
        assertTrue(field.id.isNotEmpty())
    }

    // ---------------------------------------------------------------- 记录

    @Test
    fun `按教学周搜索会把条件发对`() {
        fake.addField("文本", 1, primary = true)
        val weekId = fake.addField("教学周", 1)
        val recordId = "recA"
        fake.records[recordId] = mutableMapOf(weekId to "第15周")

        val found = client.findRecordId("t", target, "教学周", "第15周")

        assertEquals(recordId, found)
        val body = fake.requestsTo("/records/search").single().json()
        val condition = body.getJSONObject("filter").getJSONArray("conditions").getJSONObject(0)
        assertEquals("教学周", condition.getString("field_name"))
        assertEquals("is", condition.getString("operator"))
        assertEquals("第15周", condition.getJSONArray("value").getString(0))
        // 只要这一列，别把整表的 48 个格都拉回来
        assertEquals("教学周", body.getJSONArray("field_names").getString(0))
    }

    @Test
    fun `表里没有这一行时返回 null`() {
        fake.addField("教学周", 1)
        assertNull(client.findRecordId("t", target, "教学周", "第15周"))
    }

    @Test
    fun `新建记录的报文是 records 数组包 fields`() {
        val textId = fake.addField("文本", 1, primary = true)
        val id = client.createRecord(
            "t",
            target,
            linkedMapOf(textId to "第15周", "fldX" to 42, "fldY" to 1_800_000_000_000L)
        )

        assertTrue(id.startsWith("rec"))
        val body = fake.requestsTo("/batch_create").single().json()
        val fields = body.getJSONArray("records").getJSONObject(0).getJSONObject("fields")
        assertEquals("第15周", fields.getString(textId))
        assertEquals(42, fields.getInt("fldX"))
        // 日期字段必须是数字时间戳，给字符串飞书会整行拒绝
        assertEquals(1_800_000_000_000L, fields.getLong("fldY"))
    }

    @Test
    fun `空值不写进报文`() {
        // JSONObject.put(k, null) 在 org.json 里是"删掉这个键"，
        // 所以要靠显式跳过；写一个 NULL 过去飞书会当成"清空这一格"
        client.createRecord("t", target, linkedMapOf("fldA" to "x", "fldB" to null))
        val fields = fake.requestsTo("/batch_create").single().json()
            .getJSONArray("records").getJSONObject(0).getJSONObject("fields")
        assertTrue(fields.has("fldA"))
        assertTrue(!fields.has("fldB"))
    }

    @Test
    fun `改记录要带 record_id`() {
        val textId = fake.addField("文本", 1, primary = true)
        val id = client.createRecord("t", target, linkedMapOf(textId to "第15周"))

        client.updateRecord("t", target, id, linkedMapOf(textId to "第15周", "fldZ" to "✅ 正常"))

        val body = fake.requestsTo("/batch_update").last().json()
        val item = body.getJSONArray("records").getJSONObject(0)
        assertEquals(id, item.getString("record_id"))
        assertEquals("✅ 正常", item.getJSONObject("fields").getString("fldZ"))
    }

    // ---------------------------------------------------------------- 错误映射

    @Test
    fun `列被删了重建要说成结构问题`() {
        fake.businessError = 1254009 to "WrongFieldId"
        val error = runCatching { client.createRecord("t", target, mapOf("fldOld" to "x")) }
            .exceptionOrNull() as FeishuException
        assertEquals(FeishuException.Kind.STRUCTURE, error.kind)
        assertTrue(error.message.contains("列"))
    }

    @Test
    fun `没加协作者要说清楚去飞书点哪`() {
        fake.businessError = 91403 to "Forbidden"
        val error = runCatching { client.listFields("t", target) }
            .exceptionOrNull() as FeishuException
        assertEquals(FeishuException.Kind.PERMISSION, error.kind)
        // 只说"无权限"等于没说，得指到具体那一步
        assertTrue(error.message.contains("添加文档应用"))
    }

    @Test
    fun `服务器 5xx 归到可重试`() {
        fake.httpStatus = 500
        val error = runCatching { client.listFields("t", target) }
            .exceptionOrNull() as FeishuException
        assertEquals(FeishuException.Kind.SERVER, error.kind)
        assertTrue(error.retryable)
    }

    @Test
    fun `权限问题不该重试`() {
        fake.businessError = 91403 to "Forbidden"
        val error = runCatching { client.listFields("t", target) }
            .exceptionOrNull() as FeishuException
        // 权限错误重试一百次也还是权限错误，只会让人多等 7 秒
        assertTrue(!error.retryable)
    }

    @Test
    fun `连不上服务器归到网络问题`() {
        fake.stop()
        val error = runCatching { client.listFields("t", target) }
            .exceptionOrNull() as FeishuException
        assertEquals(FeishuException.Kind.NETWORK, error.kind)
        assertTrue(error.retryable)
        // 重新起一个，避免 tearDown 里重复 stop 抛异常
        fake = FakeFeishuServer().start()
    }

    @Test
    fun `不认识的错误码保留原值方便去搜`() {
        fake.businessError = 1234567 to "something new"
        val error = runCatching { client.listFields("t", target) }
            .exceptionOrNull() as FeishuException
        assertEquals(FeishuException.Kind.UNKNOWN, error.kind)
        assertTrue(error.message.contains("1234567"))
        assertNotNull(error.message)
    }

    // ---------------------------------------------------------------- 知识库节点

    @Test
    fun `换知识库节点走的是 wiki get_node 接口`() {
        fake.wikiNodes["wikcnNode123"] = "bascnRealApp456" to "bitable"

        val node = client.getWikiNode("t-abc", "wikcnNode123")

        val request = fake.requestsTo("/wiki/v2/spaces/get_node").single()
        assertEquals("GET", request.method)
        assertEquals("Bearer t-abc", request.auth)
        // 节点 token 放在 query 的 token= 里，不是拼在路径上
        assertTrue(request.query.contains("token=wikcnNode123"))
        assertEquals("bascnRealApp456", node.objToken)
        assertEquals("bitable", node.objType)
    }

    @Test
    fun `知识库节点读不到归到权限问题且不重试`() {
        // 131006 = 节点权限不足（应用不是知识库成员）
        fake.wikiNodeError = 131006 to "node permission denied"
        val error = runCatching { client.getWikiNode("t", "wikcnNode123") }
            .exceptionOrNull() as FeishuException
        assertEquals(FeishuException.Kind.PERMISSION, error.kind)
        assertTrue(!error.retryable)
        assertEquals(131006, error.code)
    }
}
