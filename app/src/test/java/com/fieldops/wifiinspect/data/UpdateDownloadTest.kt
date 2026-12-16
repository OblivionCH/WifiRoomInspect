package com.fieldops.wifiinspect.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 下载安装包时的摘要、进度与校验。
 *
 * 在线升级最怕两件事：**把没下完的包装上去**、**把传坏的包装上去**。
 * 这两条分别靠大小校验和 SHA-256 校验守，这里用已知向量和构造的流把每条分支钉住。
 */
class UpdateDownloadTest {

    @Test
    fun `sha256 已知向量`() {
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            UpdateDownload.sha256Hex(ByteArray(0))
        )
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            UpdateDownload.sha256Hex("abc")
        )
    }

    @Test
    fun `流式拷贝同时算摘要和进度`() {
        val payload = ByteArray(50_000) { (it * 31 % 251).toByte() }
        val out = ByteArrayOutputStream()
        val progress = ArrayList<Long>()
        val summary = UpdateDownload.copyAndDigest(
            input = ByteArrayInputStream(payload),
            output = out,
            onProgress = { progress += it }
        )
        assertEquals(payload.size.toLong(), summary.bytes)
        assertEquals(UpdateDownload.sha256Hex(payload), summary.sha256)
        assertTrue(out.toByteArray().contentEquals(payload))
        assertTrue(progress.isNotEmpty())
        assertEquals(payload.size.toLong(), progress.last())
        // 进度必须单调递增
        for (i in 1 until progress.size) {
            assertTrue(progress[i] > progress[i - 1])
        }
    }

    @Test
    fun `verify 大小与摘要都匹配时通过`() {
        val payload = "hello apk".toByteArray()
        val summary = UpdateDownload.copyAndDigest(ByteArrayInputStream(payload), ByteArrayOutputStream())
        // 清单里的 sha 大小写、首尾空格都容忍
        UpdateDownload.verify(summary, payload.size.toLong(), " ${summary.sha256.uppercase()} ")
    }

    @Test
    fun `verify 没给大小和摘要就跳过`() {
        val summary = DownloadSummary(bytes = 123, sha256 = "whatever")
        UpdateDownload.verify(summary, expectedSize = 0, expectedSha256 = "")
    }

    @Test
    fun `verify 大小不符抛固定中文`() {
        val error = assertThrows(UpdateException::class.java) {
            UpdateDownload.verify(DownloadSummary(100, "abc"), expectedSize = 120, expectedSha256 = "")
        }
        assertEquals(UpdateError.SIZE_MISMATCH, error.message)
    }

    @Test
    fun `verify 摘要不符抛固定中文`() {
        val error = assertThrows(UpdateException::class.java) {
            UpdateDownload.verify(DownloadSummary(100, "abc"), expectedSize = 100, expectedSha256 = "def")
        }
        assertEquals(UpdateError.SHA_MISMATCH, error.message)
    }

    @Test
    fun `取消后立刻抛 CancellationException`() {
        assertThrows(CancellationException::class.java) {
            UpdateDownload.copyAndDigest(
                input = ByteArrayInputStream(ByteArray(1024)),
                output = ByteArrayOutputStream(),
                cancelled = { true }
            )
        }
    }

    @Test
    fun `写盘失败识别成 UpdateWriteException`() {
        val failing = object : OutputStream() {
            override fun write(b: Int) = throw IOException("No space left on device")
            override fun write(b: ByteArray, off: Int, len: Int) = throw IOException("No space left on device")
        }
        assertThrows(UpdateWriteException::class.java) {
            UpdateDownload.copyAndDigest(ByteArrayInputStream(ByteArray(1024)), failing)
        }
    }
}
