package com.fieldops.wifiinspect.data

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 状态图失败时弹给用户的那句话。
 *
 * 这一条是用户直接看到「生成状态图失败：xxxxx 一串英文」之后加的：异常的
 * `message`（Compose 没挂 owner、MediaStore 拒绝写、EACCES）全是英文，
 * 拼给用户等于没说。这里钉住"只出固定中文、绝不漏英文原文"。
 */
class StatusImageErrorTest {

    @Test
    fun `固定中文提示原样返回`() {
        val message = "没有存储权限，请在系统设置里允许本应用访问存储后再试"
        assertEquals(message, StatusImageError.messageOf(StatusImageException(message)))
    }

    @Test
    fun `内存不足给专门的提示`() {
        assertEquals(StatusImageError.OUT_OF_MEMORY, StatusImageError.messageOf(OutOfMemoryError()))
    }

    @Test
    fun `英文异常原文不能漏给用户`() {
        val error = IllegalStateException(
            "ViewTreeLifecycleOwner not found from androidx.compose.ui.platform.ComposeView{abc}"
        )
        val message = StatusImageError.messageOf(error)
        assertEquals(StatusImageError.FALLBACK, message)
        assertFalse(message.contains("ViewTreeLifecycleOwner"))
        assertFalse(message.contains("ComposeView"))
        assertFalse(message.contains("Exception"))
    }

    @Test
    fun `写盘 EACCES 原文不能漏给用户`() {
        val message = StatusImageError.messageOf(
            IOException("open failed: EACCES (Permission denied)")
        )
        assertEquals(StatusImageError.FALLBACK, message)
        assertFalse(message.contains("EACCES"))
        assertFalse(message.contains("Permission"))
        assertTrue(message.contains("再试"))
    }
}
