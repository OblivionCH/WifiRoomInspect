package com.fieldops.wifiinspect.data

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 闪退记录（1.24.0）：把未捕获异常整理成可复制的一段文字，下次启动读一次就删。
 *
 * 没有电脑抓 logcat 时，现场闪退只能靠这份记录看清是哪一行。
 */
class CrashLogTest {

    @Test
    fun `格式化带时间_线程_异常类型与消息和堆栈`() {
        val boom = IllegalStateException("列表滚到一半炸了")
        val text = CrashLog.format(1_765_000_000_000L, Thread("main"), boom)
        assertTrue(text.contains("时间："))
        assertTrue(text.contains("线程：main"))
        assertTrue(text.contains("java.lang.IllegalStateException: 列表滚到一半炸了"))
        assertTrue(text.contains("at com.fieldops.wifiinspect.data.CrashLogTest"))
    }

    @Test
    fun `没有线程名时写未知`() {
        val text = CrashLog.format(1_765_000_000_000L, null, RuntimeException("x"))
        assertTrue(text.contains("线程：未知"))
    }

    @Test
    fun `超长内容会截断到上限并注明省略`() {
        val huge = IllegalStateException("长".repeat(CrashLog.MAX_CHARS * 2))
        val text = CrashLog.format(1_765_000_000_000L, Thread("main"), huge)
        assertTrue(text.endsWith("…（后面省略）"))
        assertEquals(CrashLog.MAX_CHARS + "\n…（后面省略）".length, text.length)
    }

    @Test
    fun `consume_没记录返回null_有记录读一次后删掉`() {
        val dir = Files.createTempDirectory("wifiinspect-crash").toFile()
        try {
            assertNull(CrashLog.consume(dir))
            val log = File(dir, CrashLog.FILE_NAME)
            log.writeText("  时间：x\n线程：main  ", Charsets.UTF_8)
            val first = CrashLog.consume(dir)
            assertNotNull(first)
            assertEquals("时间：x\n线程：main", first)
            // 只提醒一次：读过即删
            assertNull(CrashLog.consume(dir))
            assertTrue(!log.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `consume_空文件当没有记录并删掉`() {
        val dir = Files.createTempDirectory("wifiinspect-crash").toFile()
        try {
            val log = File(dir, CrashLog.FILE_NAME)
            log.writeText("   \n", Charsets.UTF_8)
            assertNull(CrashLog.consume(dir))
            assertTrue(!log.exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
