package com.fieldops.wifiinspect.data

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException

/**
 * 往目标文件写失败（磁盘满 / 没权限）。
 *
 * 单独一个类型是为了和「读网络断了」区分开：两件事都表现为 `IOException`，
 * 但一个该提示「检查网络」，另一个该提示「检查剩余存储空间」。
 */
class UpdateWriteException(cause: Throwable) : IOException(cause)

/** 一次流式下载的结果：总共收了多少字节、内容的 SHA-256。 */
data class DownloadSummary(val bytes: Long, val sha256: String)

/**
 * 下载安装包时的摘要与校验。**纯 JVM**（`MessageDigest` + 流拷贝），
 * 不碰 Android，能在单测里喂字节数组直接验。
 *
 * 边下边算 SHA-256，不把整个 APK 读进内存：安装包 6~7 MB，
 * 在老机器上整包 `readBytes()` 再算摘要没必要，也省得再读一遍盘。
 */
object UpdateDownload {

    private const val BUFFER_SIZE = 16 * 1024

    private const val HEX = "0123456789abcdef"

    fun sha256Hex(bytes: ByteArray): String =
        hexOf(MessageDigest.getInstance("SHA-256").digest(bytes))

    fun sha256Hex(text: String): String = sha256Hex(text.toByteArray(Charsets.UTF_8))

    /**
     * 把 [input] 全部拷到 [output]，同时算 SHA-256。
     *
     * @param onProgress 每写出一块回调一次，参数是**累计已写字节数**。
     * @param cancelled 返回 true 时立刻抛 [CancellationException]（用户点了「取消」）。
     */
    fun copyAndDigest(
        input: InputStream,
        output: OutputStream,
        onProgress: (Long) -> Unit = {},
        cancelled: () -> Boolean = { false }
    ): DownloadSummary {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_SIZE)
        var total = 0L
        while (true) {
            if (cancelled()) throw CancellationException("已取消下载")
            val read = input.read(buffer)
            if (read < 0) break
            if (read == 0) continue
            digest.update(buffer, 0, read)
            try {
                output.write(buffer, 0, read)
            } catch (e: IOException) {
                throw UpdateWriteException(e)
            }
            total += read
            onProgress(total)
        }
        try {
            output.flush()
        } catch (e: IOException) {
            throw UpdateWriteException(e)
        }
        return DownloadSummary(total, hexOf(digest.digest()))
    }

    /**
     * 校验下完的包：
     * - 清单给了 size（> 0）就必须字节数一致 —— 防「没下完就拿来装」
     * - 清单给了 sha256（非空）就必须摘要一致 —— 防「传输损坏 / 被替换」
     */
    fun verify(summary: DownloadSummary, expectedSize: Long, expectedSha256: String) {
        if (expectedSize > 0 && summary.bytes != expectedSize) {
            throw UpdateException(UpdateError.SIZE_MISMATCH)
        }
        val expected = expectedSha256.trim().lowercase()
        if (expected.isNotEmpty() && summary.sha256 != expected) {
            throw UpdateException(UpdateError.SHA_MISMATCH)
        }
    }

    private fun hexOf(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(HEX[v ushr 4]).append(HEX[v and 0x0F])
        }
        return sb.toString()
    }
}
