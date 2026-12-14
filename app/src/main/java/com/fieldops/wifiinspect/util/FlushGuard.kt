package com.fieldops.wifiinspect.util

import java.util.concurrent.atomic.AtomicBoolean

/**
 * 「已经有人在跑了，你就别跑了」这把锁。
 *
 * 为什么不是 `@Synchronized` 或 `Mutex.lock()`：那两样都是**排队**语义 ——
 * 第二个调用方会等第一个跑完，然后接着再跑一遍。飞书同步被重复执行没有任何意义
 * （同样的整行会再写一次），要的是**拿不到就放弃**。
 *
 * 为什么不能用界面上的 `busy` 标志：`if (busy) return` 到 `busy = true` 之间
 * 有一个窗口。飞书同步现在有三个触发源（归档后 / 网络恢复 / 进页面发现有待同步），
 * 这三个完全可能挤在同一帧里，两边都读到 `false` 就会真的并发跑两次。
 * [AtomicBoolean.compareAndSet] 把"检查"和"置位"做成一条不可分的指令。
 *
 * 用的时候必须 `try { ... } finally { release() }`：协程被取消（用户退出页面、
 * ViewModel 被销毁）时不会走正常路径，漏了 finally 这把锁就永远占着，
 * 界面上表现为"永远在同步"，点也没反应。
 */
internal class FlushGuard {

    private val busy = AtomicBoolean(false)

    /** 抢到了返回 true，并负责稍后 [release]；已经有人在跑则返回 false。 */
    fun tryAcquire(): Boolean = busy.compareAndSet(false, true)

    fun release() {
        busy.set(false)
    }

    /** 只给界面/测试看当前状态，不要用它做判断再 [tryAcquire]（那又回到有窗口的写法）。 */
    val held: Boolean get() = busy.get()
}
