package com.fieldops.wifiinspect.data

import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 闪退记录（1.24.0）：把未捕获异常的堆栈写到 `filesDir/last_crash.txt`，
 * 下次打开 App 时读出来显示 / 一键复制 —— 给现场排查「点某个按钮就闪退」用
 * （没有电脑抓 logcat 也能拿到错误类型 + 堆栈）。
 *
 * 只做两件事：安装 `Thread.setDefaultUncaughtExceptionHandler` 写文件；
 * 启动后 [consume] 读一次并删掉。写完仍交给系统默认处理器（进程照常退出）。
 */
object CrashLog {

    const val FILE_NAME = "last_crash.txt"

    /** 堆栈很长时截断，避免一次崩溃写满磁盘 / 下次启动弹窗卡死。 */
    const val MAX_CHARS = 12_000

    /** 把一次异常整理成可以阅读 / 复制的一段文字。纯函数，有单测。 */
    fun format(whenMillis: Long, thread: Thread?, throwable: Throwable): String {
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(whenMillis))
        val sw = StringWriter()
        PrintWriter(sw).use { pw ->
            pw.println("时间：$time")
            pw.println("线程：${thread?.name ?: "未知"}")
            throwable.printStackTrace(pw)
        }
        val text = sw.toString().trim()
        return if (text.length > MAX_CHARS) text.take(MAX_CHARS) + "\n…（后面省略）" else text
    }

    /**
     * 在当前进程里安装崩溃记录器。写文件用 `runCatching` 兜住 ——
     * 记录崩溃本身绝不能再次抛异常把系统默认处理器顶掉。
     */
    fun install(dir: File) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                if (!dir.exists()) dir.mkdirs()
                File(dir, FILE_NAME).writeText(
                    format(System.currentTimeMillis(), thread, error),
                    Charsets.UTF_8
                )
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** 读出上次的崩溃记录并删掉文件（只提醒一次）；没有 / 读不出来返回 null。 */
    fun consume(dir: File): String? {
        val file = File(dir, FILE_NAME)
        if (!file.isFile) return null
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
        runCatching { file.delete() }
        return text?.trim()?.takeIf { it.isNotEmpty() }
    }
}
