package com.fieldops.wifiinspect.data

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 飞书矩阵表里每一个字的生成规则。
 *
 * 这一层值得写厚一点：它出的错**不会有人怀疑到代码上**。格子里写着「✅ 正常」
 * 而现场其实是串了网，看到的老师只会觉得"这次检查挺顺"，不会去翻 App。
 * 所以判定一律转手 [RoomVerdicts]，这里只测"文字怎么拼"。
 */
class FeishuSheetTest {

    // ---------------------------------------------------------------- 造数据

    private fun room(grade: String, label: String, id: String) = RoomInfo(grade, label, id)

    private fun shot(name: String = "a.png") = ShotRecord(name, 1L, 10L)

    private fun rec(
        id: String,
        net: NetSnapshot? = null,
        shots: Int = 0,
        mark: String? = null,
        grade: String = "高一"
    ) = RoomRecord(
        grade = grade,
        id = id,
        net = net,
        shots = List(shots) { shot("$id-$it.png") },
        mark = mark
    )

    private fun okNet(ssid: String? = "HYZ-2501") = NetSnapshot(
        latencyMs = 30,
        downMbps = 20.0,
        online = true,
        normal = true,
        testedAt = 1L,
        rssi = -50,
        ssid = ssid
    )

    private fun slowLatencyNet(ssid: String? = "HYZ-2501") = NetSnapshot(
        latencyMs = 520,
        downMbps = 20.0,
        online = true,
        normal = false,
        testedAt = 1L,
        ssid = ssid
    )

    private fun slowDownNet(ssid: String? = "HYZ-2501") = NetSnapshot(
        latencyMs = 30,
        downMbps = 0.3,
        online = true,
        normal = false,
        testedAt = 1L,
        ssid = ssid
    )

    private fun offlineNet(ssid: String? = "HYZ-2501") = NetSnapshot(
        online = false,
        normal = false,
        testedAt = 1L,
        ssid = ssid
    )

    // ---------------------------------------------------------------- 格内文本

    @Test
    fun `未测留空而不是写未测`() {
        assertEquals("", FeishuSheet.cellText(RoomVerdict.NOT_TESTED, null))
    }

    @Test
    fun `无信号和两种半成品不带 SSID`() {
        val noSignal = rec("G1-01", mark = RoomMarks.NO_SIGNAL)
        assertEquals("📵 无信号", FeishuSheet.cellText(RoomVerdict.NO_SIGNAL, noSignal, "HYZ-2501"))
        assertEquals("🖼 已归档未测", FeishuSheet.cellText(RoomVerdict.ARCHIVED_ONLY, null))
        assertEquals("🖊 已测未归档", FeishuSheet.cellText(RoomVerdict.TESTED_ONLY, null))
    }

    @Test
    fun `正常格子带上实测 SSID`() {
        val text = FeishuSheet.cellText(RoomVerdict.OK, rec("G1-01", okNet(), shots = 1))
        assertEquals("✅ 正常 · HYZ-2501", text)
    }

    @Test
    fun `没有 SSID 时不要留一个孤零零的分隔符`() {
        val text = FeishuSheet.cellText(RoomVerdict.OK, rec("G1-01", okNet(ssid = null), shots = 1))
        assertEquals("✅ 正常", text)
    }

    @Test
    fun `老数据没有存 SSID 就退回登记值`() {
        // 1.11.0 之前测速不存 ssid，这时候只能拿班级登记的应连 WiFi 顶上
        val text = FeishuSheet.cellText(RoomVerdict.OFFLINE, rec("G1-01", offlineNet(null)), "HYZ-2501")
        assertEquals("❌ 连不上 · HYZ-2501", text)
    }

    @Test
    fun `串网要把两个名字都写出来`() {
        val text = FeishuSheet.cellText(
            RoomVerdict.SSID_MISMATCH,
            rec("G1-01", okNet(ssid = "HYZ-2503")),
            "HYZ-2501"
        )
        assertEquals("🔶 串网 · 实测HYZ-2503≠HYZ-2501", text)
    }

    @Test
    fun `网络差只报越线的那一项`() {
        val latency = FeishuSheet.cellText(RoomVerdict.SLOW, rec("G1-01", slowLatencyNet()))
        assertEquals("⚠️ 网络差 520ms · HYZ-2501", latency)

        val down = FeishuSheet.cellText(RoomVerdict.SLOW, rec("G1-01", slowDownNet()))
        assertEquals("⚠️ 网络差 0.3Mbps · HYZ-2501", down)
    }

    @Test
    fun `两项都达标却被判不正常时也要给个数字`() {
        // 判定门槛改过、或者数据是手工改的：不能让「网络差」三个字悬在那儿
        val odd = NetSnapshot(latencyMs = 50, downMbps = 8.0, online = true, normal = false, testedAt = 1L)
        assertEquals("50ms", FeishuSheet.slowDetail(odd))
        assertEquals("", FeishuSheet.slowDetail(null))
    }

    @Test
    fun `格子太长要截断而不是整列撑开`() {
        val longSsid = "X".repeat(200)
        val text = FeishuSheet.cellText(RoomVerdict.OK, rec("G1-01", okNet(longSsid), shots = 1))
        assertTrue(text.length <= 60)
        assertTrue(text.endsWith("…"))
    }

    @Test
    fun `结论用的是记录里存下的 SSID 而不是当前连着的`() {
        // 这是"翻历史周 / 隔夜同步"能算对的前提：
        // 事后去读系统 WiFi 只会读到"现在连着谁"
        val record = rec("G1-01", okNet(ssid = "HYZ-2503"), shots = 1)
        assertEquals(RoomVerdict.SSID_MISMATCH, FeishuSheet.verdictOf(record, "HYZ-2501"))
        assertEquals(RoomVerdict.OK, FeishuSheet.verdictOf(record, "HYZ-2503"))
    }

    // ---------------------------------------------------------------- 列名

    @Test
    fun `班号唯一时列名就用班号`() {
        val classes = listOf(room("高一", "2501", "G1-01"), room("高二", "2601", "G2-01"))
        val names = FeishuSheet.columnNames(classes)
        assertEquals("2501", names["G1-01"])
        assertEquals("2601", names["G2-01"])
    }

    @Test
    fun `老数据的 1班 重名时全部退化成完整名字`() {
        val classes = listOf(
            room("高一", "1班", "G1-01"),
            room("高二", "1班", "G2-01"),
            room("高三", "1班", "G3-01")
        )
        val names = FeishuSheet.columnNames(classes)
        // 不能让「高一」那个独占 `1班`，另两个变成「高二 1 班」—— 表头会像三种东西
        assertEquals("高一 1 班", names["G1-01"])
        assertEquals("高二 1 班", names["G2-01"])
        assertEquals("高三 1 班", names["G3-01"])
    }

    @Test
    fun `没迁移的手写班名列名要带上年级`() {
        // 高三新加的 17 班（老数据写法，没有编码）：列名只写 17班 的话，
        // 表里看不出是哪个年级，也和旁边「高三 1 班」的写法对不上
        val classes = listOf(
            room("高一", "1班", "G1-01"),
            room("高三", "1班", "G3-01"),
            room("高三", "17班", "G3-17"),
            room("高二", "实验班", "G2-99")
        )
        val names = FeishuSheet.columnNames(classes)
        assertEquals("高三 17 班", names["G3-17"])
        assertEquals("高二 实验班", names["G2-99"])
        assertEquals("高一 1 班", names["G1-01"])
        assertEquals("高三 1 班", names["G3-01"])
    }

    @Test
    fun `同年级同班号也能分出列来`() {
        val classes = listOf(
            room("高一", "1班", "G1-01"),
            room("高一", "1班", "G1-02")
        )
        val names = FeishuSheet.columnNames(classes)
        assertEquals("高一 1 班", names["G1-01"])
        assertEquals("1班(高一)", names["G1-02"])
        assertEquals(2, names.values.toSet().size)
    }

    @Test
    fun `班名撞上固定列名要避开`() {
        val classes = listOf(room("高一", "完成数", "G1-01"))
        val names = FeishuSheet.columnNames(classes)
        assertFalse(names["G1-01"] == FeishuSheet.COL_DONE)
        assertEquals("高一 完成数", names["G1-01"])
    }

    @Test
    fun `列名为空时用 id 兜底`() {
        val classes = listOf(room("高一", "   ", "G1-01"))
        assertEquals("G1-01", FeishuSheet.columnNames(classes)["G1-01"])
    }

    // ---------------------------------------------------------------- 整行

    @Test
    fun `标题和日期范围`() {
        assertEquals("第15周", FeishuSheet.weekTitle(15))
        val monday = LocalDate.of(2026, 12, 7)
        assertEquals("12-07 ~ 12-13", FeishuSheet.rangeText(monday))
        // 跨月也要对：12-28 那一周的周日是次年 1 月
        assertEquals("12-28 ~ 01-03", FeishuSheet.rangeText(LocalDate.of(2026, 12, 28)))
    }

    @Test
    fun `一整行的统计数和明细`() {
        val classes = (1..4).map { room("高一", "250$it", "G1-0$it") }
        val records = mapOf(
            "G1-01" to rec("G1-01", okNet("HYZ-2501"), shots = 1),
            "G1-02" to rec("G1-02", offlineNet("HYZ-2502")),
            "G1-03" to rec("G1-03", mark = RoomMarks.NO_SIGNAL)
            // G1-04 一条记录都没有
        )

        val row = FeishuSheet.buildRow(
            weekNo = 15,
            monday = LocalDate.of(2026, 12, 7),
            classes = classes,
            records = records,
            expectedSsids = emptyMap(),
            syncedAtMs = 1_800_000_000_000L
        )

        assertEquals("第15周", row.title)
        assertEquals(4, row.counts.expected)
        assertEquals(1, row.counts.done)
        assertEquals(1, row.counts.abnormal)
        assertEquals(1, row.counts.noSignal)
        assertEquals(1, row.counts.notTested)
        assertEquals("2502 连不上；2503 无信号", row.detail)
        assertEquals(4, row.cells.size)
        assertEquals("", row.cells[3].text)
        assertEquals(3, row.filledCells)
    }

    @Test
    fun `已测未归档不算完成也不算未测`() {
        val classes = listOf(room("高一", "2501", "G1-01"))
        val records = mapOf("G1-01" to rec("G1-01", okNet()))
        val row = FeishuSheet.buildRow(15, LocalDate.of(2026, 12, 7), classes, records)
        assertEquals(0, row.counts.done)
        assertEquals(0, row.counts.notTested)
        assertEquals(0, row.counts.abnormal)
        assertEquals("2501 未归档", row.detail)
    }

    @Test
    fun `行字段同时含固定列和班列`() {
        val classes = listOf(room("高一", "2501", "G1-01"))
        val records = mapOf("G1-01" to rec("G1-01", okNet(), shots = 1))
        val fields = FeishuSheet.buildRow(15, LocalDate.of(2026, 12, 7), classes, records).fields()

        assertEquals("第15周", fields[FeishuSheet.COL_WEEK])
        assertEquals("12-07 ~ 12-13", fields[FeishuSheet.COL_RANGE])
        assertEquals(1, fields[FeishuSheet.COL_EXPECTED])
        assertEquals(1, fields[FeishuSheet.COL_DONE])
        assertEquals("✅ 正常 · HYZ-2501", fields["2501"])
        // 日期字段必须给毫秒时间戳，给字符串飞书会整行拒绝
        assertTrue(fields[FeishuSheet.COL_WEEK_START] is Long)
        assertTrue(fields[FeishuSheet.COL_SYNCED_AT] is Long)
        assertTrue(fields[FeishuSheet.COL_EXPECTED] is Int)
    }

    @Test
    fun `一周刚开始时一行也能建出来`() {
        val row = FeishuSheet.buildRow(
            weekNo = 1,
            monday = LocalDate.of(2026, 9, 1),
            classes = emptyList(),
            records = emptyMap()
        )
        assertEquals(0, row.counts.expected)
        assertEquals("", row.detail)
        assertTrue(row.cells.isEmpty())
    }

    // ---------------------------------------------------------------- 明细列

    @Test
    fun `明细太多时只列前几个再报总数`() {
        val many = (1..30).map { "25%02d 连不上".format(it) }
        val text = FeishuSheet.detailText(many)
        assertTrue(text.length <= 181)
        assertTrue(text.contains("共 30 个"))
    }

    @Test
    fun `明细按分号截断不砍班号`() {
        val many = (1..30).map { "2501 连不上因为认证页面一直弹出来没法关闭也没法跳过" }
        val text = FeishuSheet.detailText(many)
        assertTrue(text.length <= 181)
        // 截断点必须落在分隔符上：最后一段只能是省略号，不能是半个班号
        assertEquals("…", text.substringAfterLast('；').trim())
    }

    @Test
    fun `空明细是空字符串而不是一句无异常`() {
        assertEquals("", FeishuSheet.detailText(emptyList()))
    }

    // ---------------------------------------------------------------- 初始化周行

    @Test
    fun `预建的周行只写身份信息不写统计数`() {
        val row = FeishuSheet.initRow(18, LocalDate.of(2027, 1, 11), expectedCount = 48)
        val fields = row.initFields()

        assertEquals("第18周", fields[FeishuSheet.COL_WEEK])
        assertEquals("01-11 ~ 01-17", fields[FeishuSheet.COL_RANGE])
        assertEquals(48, fields[FeishuSheet.COL_EXPECTED])
        // 还没到的那一周不能写「未测数 48」—— 那看着像"测完了都是 0"
        assertFalse(fields.containsKey(FeishuSheet.COL_NOT_TESTED))
        assertFalse(fields.containsKey(FeishuSheet.COL_SYNCED_AT))
        assertFalse(fields.containsKey(FeishuSheet.COL_DONE))
    }

    // ---------------------------------------------------------------- 落盘往返

    @Test
    fun `存下来的 ssid 读回来还能判串网`() {
        // 1.11.0 加 `NetSnapshot.ssid` 时最容易漏的一环：字段加了、读写了，
        // 但测速那一刻没往里写 —— 于是它永远是 null，串网在飞书里永远判不出来，
        // 而且不报任何错。这条用例把"写端"和"读端"一起钉住。
        val original = NetSnapshot(
            latencyMs = 30,
            downMbps = 20.0,
            online = true,
            normal = true,
            testedAt = 1L,
            rssi = -62,
            ssid = "HYZ-2503"
        )
        val restored = NetSnapshot.fromJson(original.toJson())
        assertEquals("HYZ-2503", restored?.ssid)
        assertEquals(-62, restored?.rssi)

        val record = RoomRecord(grade = "高一", id = "G1-01", net = restored, shots = listOf(shot()))
        assertEquals(RoomVerdict.SSID_MISMATCH, FeishuSheet.verdictOf(record, "HYZ-2501"))
        assertEquals(
            "🔶 串网 · 实测HYZ-2503≠HYZ-2501",
            FeishuSheet.cellText(RoomVerdict.SSID_MISMATCH, record, "HYZ-2501")
        )
    }
}
