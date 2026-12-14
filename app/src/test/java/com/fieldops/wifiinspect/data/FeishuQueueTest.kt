package com.fieldops.wifiinspect.data

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 待同步队列。
 *
 * 这一层的关键不是"能存能取"，而是两个**只在断网时才显形**的性质：
 * 1. 同周同班去重 —— 否则一个班改十次就是十条，flush 一次要写十遍整行
 * 2. 坏数据自动丢弃 —— 一条 `week=0` 的记录如果留着，flush 永远失败，
 *    界面上「待同步 1 条」就永远清零不了，用户会以为同步坏了
 */
class FeishuQueueTest {

    private lateinit var dir: File
    private lateinit var queue: FeishuQueue
    private lateinit var index: FeishuRowIndex

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("wifiinspect-feishu").toFile()
        queue = FeishuQueue(FeishuQueue.fileOf(dir))
        index = FeishuRowIndex(FeishuRowIndex.fileOf(dir))
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    @Test
    fun `入队后能数出待同步条数`() {
        queue.append(15, "G1-01", 100L)
        queue.append(15, "G1-02", 200L)
        assertEquals(2, queue.pendingCount())
        assertEquals(listOf(15), queue.pendingWeeks())
    }

    @Test
    fun `同一个班同一周只留一条`() {
        queue.append(15, "G1-01", 100L)
        queue.append(15, "G1-01", 300L)
        assertEquals(1, queue.pendingCount())
        assertEquals(300L, queue.itemsOf(15).single().at)
    }

    @Test
    fun `时间戳只增不减`() {
        // 乱序到达（两次写入跨线程）时不能让 at 回退，否则「等了多久」会算负
        queue.append(15, "G1-01", 300L)
        queue.append(15, "G1-01", 100L)
        assertEquals(300L, queue.itemsOf(15).single().at)
    }

    @Test
    fun `多周按周号升序`() {
        queue.append(16, "G1-01", 100L)
        queue.append(15, "G1-01", 100L)
        queue.append(16, "G1-02", 100L)
        assertEquals(listOf(15, 16), queue.pendingWeeks())
        assertEquals(3, queue.pendingCount())
    }

    @Test
    fun `写成功后只清这一周`() {
        queue.append(15, "G1-01", 100L)
        queue.append(16, "G1-01", 100L)
        val rest = queue.removeWeek(15)
        assertEquals(1, rest.size)
        assertEquals(listOf(16), queue.pendingWeeks())
    }

    @Test
    fun `非法周号和空班号直接忽略`() {
        // 教学周没设置时上游会传 0；这不是错误操作，是"还没设开学日期"，别把主流程炸掉
        assertTrue(queue.append(0, "G1-01", 1L).isEmpty())
        assertTrue(queue.append(15, "  ", 1L).isEmpty())
        assertEquals(0, queue.pendingCount())
    }

    @Test
    fun `换一个实例还能读回来`() {
        queue.append(15, "G1-01", 100L)
        val reopened = FeishuQueue(FeishuQueue.fileOf(dir))
        assertEquals(1, reopened.pendingCount())
    }

    @Test
    fun `文件被写坏时当空队列处理`() {
        FeishuQueue.fileOf(dir).writeText("{ 这不是 json", Charsets.UTF_8)
        assertEquals(0, queue.pendingCount())
        // 坏文件不能把后续入队也废掉
        assertEquals(1, queue.append(15, "G1-01", 1L).size)
    }

    @Test
    fun `坏行在读的时候就被丢掉`() {
        val file = FeishuQueue.fileOf(dir)
        file.writeText(
            """{"schemaVersion":1,"items":[
              {"week":0,"id":"G1-01","at":1},
              {"week":15,"id":"","at":1},
              {"week":15,"id":"G1-02","at":1}]}""",
            Charsets.UTF_8
        )
        assertEquals(1, queue.pendingCount())
        assertEquals("G1-02", queue.itemsOf(15).single().classId)
    }

    @Test
    fun `清空之后一条都不剩`() {
        queue.append(15, "G1-01", 100L)
        assertTrue(queue.clear().isEmpty())
        assertEquals(0, queue.pendingCount())
    }

    // ------------------------------------------------------------ 入队时的日期

    @Test
    fun `入队时记下的周一会跟着落盘`() {
        queue.append(15, "G1-01", 100L, mondayKey = "2026-12-07")
        // 关键：换实例读回来还在。只存内存的话，杀一次进程就失去校验依据，
        // 那条待同步会静静写进隔壁那行
        val reopened = FeishuQueue(FeishuQueue.fileOf(dir))
        assertEquals("2026-12-07", reopened.itemsOf(15).single().mondayKey)
    }

    @Test
    fun `同一个班再来一次时新日期覆盖旧日期`() {
        // 老师把「这周其实是第 16 周」改回来了，这个班的第 15 周重新归档 ——
        // 队列里那一条要跟着更新成新的那一周，否则永远对不上号
        queue.append(15, "G1-01", 100L, mondayKey = "2026-12-14")
        queue.append(15, "G1-01", 200L, mondayKey = "2026-12-07")
        assertEquals("2026-12-07", queue.itemsOf(15).single().mondayKey)
    }

    @Test
    fun `后写的没带日期时不许把已知日期冲成空`() {
        // 有的调用点（比如重放旧数据）算不出周一，会传空串。空串覆盖过去，
        // 这条记录就再也校验不了了，等于白记
        queue.append(15, "G1-01", 100L, mondayKey = "2026-12-07")
        queue.append(15, "G1-01", 200L)
        assertEquals("2026-12-07", queue.itemsOf(15).single().mondayKey)
    }

    @Test
    fun `老版本留下的记录读出来是空日期`() {
        // 1.10.x 写的队列没有 monday 字段。读成空串 = 不做日期校验，不能读崩
        val file = FeishuQueue.fileOf(dir)
        file.writeText(
            """{"schemaVersion":1,"items":[{"week":15,"id":"G1-01","at":1}]}""",
            Charsets.UTF_8
        )
        assertEquals("", queue.itemsOf(15).single().mondayKey)
    }

    @Test
    fun `没有日期时不写这个字段`() {
        // 空串照写会让文件里多一堆 "monday":""，而且没法区分"没记"和"记了空"
        queue.append(15, "G1-01", 100L)
        assertTrue(!FeishuQueue.fileOf(dir).readText(Charsets.UTF_8).contains("monday"))
    }

    // ---------------------------------------------------------------- 行缓存

    @Test
    fun `记录 id 能存能取`() {
        assertNull(index.get(15))
        index.put(15, "recABC")
        assertEquals("recABC", index.get(15))
        // 换实例：缓存要落盘，否则每次冷启动都要重新搜一遍
        assertEquals("recABC", FeishuRowIndex(FeishuRowIndex.fileOf(dir)).get(15))
    }

    @Test
    fun `整份作废之后查不到`() {
        index.put(15, "recABC")
        index.put(16, "recDEF")
        index.clear()
        assertNull(index.get(15))
        assertTrue(index.all().isEmpty())
    }

    @Test
    fun `删一行不影响别的行`() {
        index.put(15, "recABC")
        index.put(16, "recDEF")
        index.remove(15)
        assertNull(index.get(15))
        assertNotNull(index.get(16))
    }

    @Test
    fun `缓存丢了也不致命`() {
        // 这个文件是优化不是数据源：删掉最多多一次搜索，不会丢东西
        FeishuRowIndex.fileOf(dir).delete()
        assertNull(index.get(15))
        index.put(15, "recABC")
        assertEquals("recABC", index.get(15))
    }
}
