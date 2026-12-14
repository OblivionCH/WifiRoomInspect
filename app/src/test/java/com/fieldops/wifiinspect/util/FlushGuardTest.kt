package com.fieldops.wifiinspect.util

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「拿不到就放弃」这把锁。
 *
 * 为什么值得单独测：飞书同步现在有三个触发源（归档后、网络恢复、进页面发现有待同步），
 * 原来靠界面上那个 `busy` 标志挡，`if (busy) return` 到 `busy = true` 之间是敞开的 ——
 * 三个触发源挤在同一帧里就会真的并发跑两次同步，往飞书多写一遍同样的整行。
 * 这类 bug 在真机上几乎复现不出来（时间窗口几十微秒），只能靠这里钉住。
 */
class FlushGuardTest {

    @Test
    fun `第一次能拿到，第二次拿不到`() {
        val guard = FlushGuard()
        assertTrue(guard.tryAcquire())
        assertFalse(guard.tryAcquire())
    }

    @Test
    fun `放开之后又能拿到`() {
        // 不放开的后果比并发更糟：界面永远显示"正在同步"，点也没反应
        val guard = FlushGuard()
        guard.tryAcquire()
        guard.release()
        assertTrue(guard.tryAcquire())
        assertTrue(guard.held)
    }

    @Test
    fun `八个线程一起抢只有一个抢到`() {
        val guard = FlushGuard()
        val winners = AtomicInteger(0)
        val losersDone = CountDownLatch(7)
        val ready = CountDownLatch(8)
        val go = CountDownLatch(1)
        val threads = (1..8).map {
            Thread {
                ready.countDown()
                go.await(5, TimeUnit.SECONDS)
                if (guard.tryAcquire()) {
                    winners.incrementAndGet()
                    // 抢到的人先不放，等另外 7 个都试过 —— 用等待代替 sleep(30)，
                    // 免得机器慢的时候有人"睡过了"锁已经放开，测试偶发失败
                    losersDone.await(5, TimeUnit.SECONDS)
                    guard.release()
                } else {
                    losersDone.countDown()
                }
            }.apply { start() }
        }
        assertTrue(ready.await(5, TimeUnit.SECONDS))
        go.countDown()
        threads.forEach { it.join(5000) }

        assertEquals(1, winners.get())
        assertFalse(guard.held)
    }
}
