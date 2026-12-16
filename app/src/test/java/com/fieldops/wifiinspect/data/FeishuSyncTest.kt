package com.fieldops.wifiinspect.data

import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 同步编排的**端到端**核验：本地队列 → HTTP → 假飞书。
 *
 * 计划里这一层的验收是「点同步，飞书出现第 15 周一行、48 格有字」，那要真机。
 * 但"那一行长什么样"完全可以在本机验：起一个假服务器，让它按真飞书的协议回话，
 * 然后断言建出来的记录里**每一列的值**都对。
 *
 * 最该钉住的两条性质：
 * 1. **写成功才删队列** —— 反过来的话，失败那次的改动会静默消失，界面却显示"同步成功"
 * 2. **主键兜底** —— 飞书新建表的第一列叫「文本」且是主键，不写它的话第一行侥幸成功、
 *    第二行起全部失败，报错还和周号重复长得一模一样
 */
class FeishuSyncTest {

    private class FakeStore : KeyValueStore {
        val map = LinkedHashMap<String, String>()
        override fun getString(key: String): String? = map[key]
        override fun putString(key: String, value: String?) {
            if (value == null) map.remove(key) else map[key] = value
        }
        override fun remove(key: String) {
            map.remove(key)
        }
    }

    private lateinit var fake: FakeFeishuServer
    private lateinit var dir: File
    private lateinit var config: FeishuConfig
    private lateinit var queue: FeishuQueue
    private lateinit var index: FeishuRowIndex
    private lateinit var sync: FeishuSync

    private val monday = LocalDate.of(2026, 12, 7)
    private val textField = "文本"

    private val classes = (1..4).map { RoomInfo("高一", "250$it", "G1-0$it") }

    /** 四个班刚好覆盖四种结论：正常 / 连不上 / 无信号 / 未测。 */
    private val records = mapOf(
        "G1-01" to RoomRecord(
            grade = "高一",
            id = "G1-01",
            shots = listOf(ShotRecord("a.png", 1L, 10L)),
            net = NetSnapshot(
                latencyMs = 30,
                downMbps = 20.0,
                online = true,
                normal = true,
                testedAt = 1L,
                ssid = "HYZ-2501"
            )
        ),
        "G1-02" to RoomRecord(
            grade = "高一",
            id = "G1-02",
            net = NetSnapshot(online = false, normal = false, testedAt = 1L, ssid = "HYZ-2502")
        ),
        "G1-03" to RoomRecord(grade = "高一", id = "G1-03", mark = RoomMarks.NO_SIGNAL)
    )

    @Before
    fun setUp() {
        fake = FakeFeishuServer().start()
        // 真实场景：用户新建的多维表格，第一列是默认的「文本」，且是主键
        fake.addField(textField, 1, primary = true)

        dir = Files.createTempDirectory("wifiinspect-feishu-sync").toFile()
        config = FeishuConfig(FakeStore()).apply {
            saveCredentials(FeishuCredentials("cli_a1b2c3d4e5f6", "s3cr3tValue0123456789"))
            saveBinding("s1", FeishuTarget("bascnAbCdEf123", "tblXyZ789"), "https://x/base/bascnAbCdEf123?table=tblXyZ789")
        }
        queue = FeishuQueue(FeishuQueue.fileOf(dir))
        index = FeishuRowIndex(FeishuRowIndex.fileOf(dir))
        sync = FeishuSync(
            schoolId = "s1",
            config = config,
            client = FeishuClient(context = null, baseUrl = fake.baseUrl),
            queue = queue,
            index = index,
            source = { weekNo ->
                if (weekNo == UNREACHABLE_WEEK) null else inputOf(weekNo)
            }
        )
    }

    @After
    fun tearDown() {
        fake.stop()
        dir.deleteRecursively()
    }

    private fun inputOf(weekNo: Int) = FeishuWeekInput(
        weekNo = weekNo,
        monday = monday.plusWeeks((weekNo - 15).toLong()),
        classes = classes,
        records = records,
        expectedSsids = mapOf("G1-01" to "HYZ-2501", "G1-02" to "HYZ-2502")
    )

    private fun createdFields(): JSONObject =
        fake.requestsTo("/batch_create").first().json()
            .getJSONArray("records").getJSONObject(0).getJSONObject("fields")

    // ---------------------------------------------------------------- 首次同步

    @Test
    fun `第一次同步会补齐所有列并建出一整行`() {
        queue.append(15, "G1-01")
        val report = sync.flush()

        assertEquals(listOf(15), report.synced)
        assertNull(report.error)
        assertEquals(0, report.pending)
        // 10 个固定列 + 4 个班列，全部由 App 补出来
        assertEquals(14, report.createdColumns.size)

        val fields = createdFields()
        assertEquals("第15周", fields.getString(FeishuSheet.COL_WEEK))
        assertEquals("12-07 ~ 12-13", fields.getString(FeishuSheet.COL_RANGE))
        assertEquals(4, fields.getInt(FeishuSheet.COL_EXPECTED))
        assertEquals(1, fields.getInt(FeishuSheet.COL_DONE))
        assertEquals(1, fields.getInt(FeishuSheet.COL_ABNORMAL))
        assertEquals(1, fields.getInt(FeishuSheet.COL_NO_SIGNAL))
        assertEquals(1, fields.getInt(FeishuSheet.COL_NOT_TESTED))
        assertEquals("2502 连不上；2503 无信号", fields.getString(FeishuSheet.COL_DETAIL))
        assertTrue(fields.getLong(FeishuSheet.COL_WEEK_START) > 0L)

        // 格子
        assertEquals("✅ 正常 · HYZ-2501", fields.getString("2501"))
        assertEquals("❌ 连不上 · HYZ-2502", fields.getString("2502"))
        assertEquals("📵 无信号", fields.getString("2503"))
        // 未测格写空串（不是漏写）：漏写的话上一次的值会留在那里
        assertEquals("", fields.getString("2504"))
        // 报文的 key 全是列名，没有任何 fld… 的 field_id
        assertTrue(fields.keys().asSequence().none { it.startsWith("fld") })
    }

    @Test
    fun `主键不是教学周时也要写周号进去`() {
        queue.append(15, "G1-01")
        sync.flush()

        val fields = createdFields()
        // 这一条是 1.11.0 后期才补的：不写主键，第二行起 batch_create 会失败
        assertEquals("第15周", fields.getString(textField))
    }

    @Test
    fun `写成功后队列清空、行号缓存落下`() {
        queue.append(15, "G1-01")
        queue.append(15, "G1-02")
        assertEquals(2, queue.pendingCount())

        sync.flush()

        assertEquals(0, queue.pendingCount())
        assertNotNull(index.get(15))
        assertTrue(config.lastSyncAt() > 0L)
    }

    @Test
    fun `一次读表结构只发一次 token 和一次列清单`() {
        queue.append(15, "G1-01")
        queue.append(16, "G1-01")
        sync.flush()

        // token 有 2 小时缓存、列集合在同一次 flush 里复用 —— 否则 20 周就是 20 次无效请求
        assertEquals(1, fake.requestsTo("tenant_access_token").size)
        assertEquals(1, fake.requestsTo("/fields").count { it.method == "GET" } + 0)
    }

    @Test
    fun `旧版建出来的 17班 列会原地改名成 高三 17 班`() {
        // 1.16.0 及以前：唯一的手写班名直接当列名，高三新加的 17 班在表里叫「17班」，
        // 看不出年级，也和旁边的「高三 1 班」对不上。新规则下列名带年级；
        // 表里已经有的旧列原地改名复用，别留下「17班」+「高三 17 班」两列。
        val legacyClasses = listOf(
            RoomInfo("高一", "1班", "G1-01"),
            RoomInfo("高三", "1班", "G3-01"),
            RoomInfo("高三", "17班", "G3-17")
        )
        val legacyId = fake.addField("17班", 1)
        val legacySync = FeishuSync("s1", config, FeishuClient(null, fake.baseUrl), queue, index) { weekNo ->
            FeishuWeekInput(weekNo, monday.plusWeeks((weekNo - 15).toLong()), legacyClasses, emptyMap())
        }
        queue.append(15, "G3-17")

        val report = legacySync.flush()

        assertEquals(listOf(15), report.synced)
        assertNull(report.error)
        assertEquals(1, fake.fields.count { it.first.name == "高三 17 班" })
        assertEquals(0, fake.fields.count { it.first.name == "17班" })
        assertEquals("高三 17 班", fake.fields.first { it.second == legacyId }.first.name)
        // 写进去的 key 是改名后的列名；两个重名 1 班 仍按老规矩带年级
        val fields = createdFields()
        assertTrue(fields.has("高三 17 班"))
        assertTrue(fields.has("高一 1 班"))
        assertTrue(fields.has("高三 1 班"))
        // 固定 10 列 + 2 个新建班列（17班 是改名来的，不算新建）
        assertEquals(12, report.createdColumns.size)
    }

    @Test
    fun `表里没有旧列时按新规则建出带年级的列名`() {
        val classes = listOf(RoomInfo("高三", "17班", "G3-17"))
        val freshSync = FeishuSync("s1", config, FeishuClient(null, fake.baseUrl), queue, index) { weekNo ->
            FeishuWeekInput(weekNo, monday.plusWeeks((weekNo - 15).toLong()), classes, emptyMap())
        }
        queue.append(15, "G3-17")

        val report = freshSync.flush()

        assertEquals(listOf(15), report.synced)
        assertNull(report.error)
        assertTrue(fake.fields.any { it.first.name == "高三 17 班" })
        assertTrue(fake.fields.none { it.first.name == "17班" })
    }

    // ---------------------------------------------------------------- 再次同步

    @Test
    fun `同一周再同步是改不是新建`() {
        queue.append(15, "G1-01")
        sync.flush()
        assertEquals(1, fake.requestsTo("/batch_create").size)

        queue.append(15, "G1-04")
        sync.flush()

        // 仍然只有一行，走的是 batch_update
        assertEquals(1, fake.requestsTo("/batch_create").size)
        assertEquals(1, fake.requestsTo("/batch_update").size)
        assertEquals(1, fake.records.size)
    }

    @Test
    fun `缓存丢了就靠搜索找回那一行`() {
        queue.append(15, "G1-01")
        sync.flush()
        val recordId = index.get(15)

        // 模拟：清缓存（换手机、删了 feishu-rows.json）
        index.clear()
        queue.append(15, "G1-02")
        sync.flush()

        assertEquals(1, fake.records.size)
        assertEquals(recordId, index.get(15))
        assertTrue(fake.requestsTo("/records/search").isNotEmpty())
        assertEquals(1, fake.requestsTo("/batch_create").size)
    }

    @Test
    fun `缓存里是别的表的 id 时能自愈`() {
        queue.append(15, "G1-01")
        sync.flush()
        val good = index.get(15)

        // 模拟：用户换过表，缓存里留着上一张表的 record_id
        index.put(15, "recFromAnotherTable")
        queue.append(15, "G1-03")
        sync.flush()

        // update 失败 → 作废缓存 → 搜索找到真行 → 改它，而不是又建一行
        assertEquals(1, fake.records.size)
        assertEquals(good, index.get(15))
        assertEquals(1, fake.requestsTo("/batch_create").size)
    }

    // ---------------------------------------------------------------- 跨学期

    @Test
    fun `教学周锚点改过之后不往旧的那一周写`() {
        // 现场顺序：老师按旧锚点（第15周=12-14）归档 → 发现锚点填错了 → 改成 12-07。
        // 队列里那条"第15周待同步"记的日期是 12-14，和现在算出来的 12-07 对不上，
        // 说明它采的是另一周的数据。写进表现在反而错：日期范围会和实际那天不符
        queue.append(15, "G1-01", mondayKey = "2026-12-14")

        val report = sync.flush()

        assertEquals(listOf(15), report.dropped)
        assertTrue(report.synced.isEmpty())
        assertEquals(0, queue.pendingCount())
        // 一格都不许写
        assertTrue(fake.requestsTo("/batch_create").isEmpty())
        assertTrue(fake.requestsTo("/batch_update").isEmpty())
        assertTrue(fake.records.isEmpty())
        // 这不是错误：网络通、权限够、表也没坏。做成红色报错会让人去查网络
        assertNull(report.error)
        assertTrue(report.ok)
    }

    @Test
    fun `锚点对得上的那一周照常写`() {
        // 只有对不上号的才丢，别把整次同步连坐掉
        queue.append(15, "G1-01", mondayKey = "2026-12-13") // 对不上
        queue.append(16, "G1-01", mondayKey = monday.plusWeeks(1).toString()) // 对得上

        val report = sync.flush()

        assertEquals(listOf(15), report.dropped)
        assertEquals(listOf(16), report.synced)
        assertEquals(1, fake.records.size)
        assertEquals(0, queue.pendingCount())
        assertEquals("第16周", createdFields().getString(FeishuSheet.COL_WEEK))
    }

    @Test
    fun `老队列记录没有日期时照写不误`() {
        // 1.10.x 留下的队列没有日期可比，只能信它。宁可写也不静默丢
        queue.append(15, "G1-01")

        val report = sync.flush()

        assertEquals(listOf(15), report.synced)
        assertTrue(report.dropped.isEmpty())
        assertEquals(1, fake.records.size)
    }

    @Test
    fun `又有跳过又有读不到时两件事都要说出来`() {
        // 只报「读不到」的话，用户完全不知道还有一周期被悄悄跳过了
        queue.append(15, "G1-01", mondayKey = "2026-12-14")
        queue.append(UNREACHABLE_WEEK, "G1-01")

        val report = sync.flush()

        assertEquals(listOf(15), report.dropped)
        assertEquals(listOf(UNREACHABLE_WEEK), report.failed)
        assertTrue(report.error!!.contains("读不到"))
        assertTrue(report.error!!.contains("第 15 周"))
        // 读不到那条还留着等下次；被跳过的那条已经清了
        assertEquals(1, queue.pendingCount())
        assertEquals(listOf(UNREACHABLE_WEEK), queue.pendingWeeks())
    }

    // ---------------------------------------------------------------- 失败时不许丢

    @Test
    fun `权限错误时队列不清空`() {
        fake.businessError = 91403 to "Forbidden"
        queue.append(15, "G1-01")

        val report = sync.flush()

        assertTrue(report.synced.isEmpty())
        assertEquals(listOf(15), report.failed)
        assertEquals(1, queue.pendingCount())
        assertTrue(report.error!!.contains("添加文档应用"))
    }

    @Test
    fun `固定列类型被改过要说清是哪一列`() {
        fake.addField(FeishuSheet.COL_DONE, 3) // 单选，应该是数字
        queue.append(15, "G1-01")

        val report = sync.flush()

        assertEquals(1, queue.pendingCount())
        assertTrue(report.error!!.contains(FeishuSheet.COL_DONE))
        assertTrue(report.error!!.contains("类型"))
    }

    @Test
    fun `算不出那一周的数据就不动队列`() {
        queue.append(UNREACHABLE_WEEK, "G1-01")

        val report = sync.flush()

        assertEquals(listOf(UNREACHABLE_WEEK), report.failed)
        assertEquals(1, queue.pendingCount())
        assertTrue(report.error!!.contains("读不到"))
    }

    @Test
    fun `没配凭证不联网也不报错队列`() {
        val bare = FeishuConfig(FakeStore())
        val bareSync = FeishuSync(
            "s1", bare, FeishuClient(null, fake.baseUrl), queue, index
        ) { inputOf(it) }
        queue.append(15, "G1-01")

        val report = bareSync.flush()

        assertEquals(1, queue.pendingCount())
        assertTrue(report.error!!.contains("App ID"))
        assertTrue(fake.requests.isEmpty())
    }

    // ---------------------------------------------------------------- 知识库链接

    @Test
    fun `知识库节点换成真 app_token 之后表就能用`() {
        // 表建在知识库里时链接是 /wiki/<节点 token>。节点 token 不是 app_token，
        // 要先调 wiki get_node 换 —— 换出来的才是 Bitable 接口认的那一段
        fake.wikiNodes["wikcnNode123"] = "bascnRealApp456" to "bitable"

        val target = sync.resolveWikiTarget("wikcnNode123", "tblXyZ789")

        assertEquals("bascnRealApp456", target.appToken)
        assertEquals("tblXyZ789", target.tableId)
        assertTrue(fake.requestsTo("/wiki/v2/spaces/get_node").isNotEmpty())
        // 换出来的 target 落成绑定之后，整条链路（token → 列清单）照常走 Bitable 接口，
        // 不需要任何 wiki 环节 —— 保存设置那一步就是这么接的
        config.saveBinding("s1", target, "https://x.feishu.cn/wiki/wikcnNode123?table=tblXyZ789")
        val connection = sync.test()
        assertTrue(connection.ok)
        assertEquals(FeishuSheet.FIXED_COLUMNS.size, connection.missingColumns.size)
    }

    @Test
    fun `知识库节点不是多维表格时说清楚`() {
        fake.wikiNodes["wikcnNode123"] = "doxcnDoc456" to "docx"

        val error = runCatching { sync.resolveWikiTarget("wikcnNode123", "tblXyZ789") }
            .exceptionOrNull() as FeishuException

        assertTrue(error.message.contains("不是多维表格"))
        assertTrue(error.message.contains("docx"))
    }

    @Test
    fun `没开知识库权限时告诉去哪儿开`() {
        fake.wikiNodeError = 99991672 to "permission denied"

        val error = runCatching { sync.resolveWikiTarget("wikcnNode123", "tblXyZ789") }
            .exceptionOrNull() as FeishuException

        // 不能套 Bitable 那句「把应用加成协作者」—— 这里连表都没读到，缺的是 API 权限
        assertTrue(error.message.contains("查看知识空间节点信息"))
        assertTrue(error.message.contains("发布"))
        assertTrue(!error.retryable)
    }

    @Test
    fun `应用不是知识库成员时指向成员设置`() {
        fake.wikiNodeError = 131006 to "wiki space permission denied"

        val error = runCatching { sync.resolveWikiTarget("wikcnNode123", "tblXyZ789") }
            .exceptionOrNull() as FeishuException

        assertTrue(error.message.contains("知识库"))
        assertTrue(error.message.contains("成员"))
        assertTrue(!error.retryable)
    }

    // ---------------------------------------------------------------- 初始化周行

    @Test
    fun `初始化只建还没建过的那几行`() {
        val report = sync.initWeeks(count = 3)

        assertEquals(listOf(1, 2, 3), report.synced.sorted())
        assertEquals(3, fake.records.size)
        // 只写身份列，不写统计数 —— 还没到的那一周不能显示「未测 48」
        val first = fake.records.values.first()
        assertNull(first[FeishuSheet.COL_NOT_TESTED])
        assertNull(first[FeishuSheet.COL_DONE])
        assertNotNull(first[FeishuSheet.COL_EXPECTED])

        // 再跑一遍不会重复建
        val again = sync.initWeeks(count = 3)
        assertTrue(again.synced.isEmpty())
        assertEquals(3, fake.records.size)
    }

    // ---------------------------------------------------------------- 测试连接

    @Test
    fun `测试连接会报缺几列`() {
        val connection = sync.test()
        assertTrue(connection.ok)
        assertEquals(FeishuSheet.FIXED_COLUMNS.size, connection.missingColumns.size)
        assertTrue(connection.message.contains("缺 10 列"))
    }

    private companion object {
        /** source 对它返回 null，用来验"算不出这一周"的分支。 */
        const val UNREACHABLE_WEEK = 99
    }
}
