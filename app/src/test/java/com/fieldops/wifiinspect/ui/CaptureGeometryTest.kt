package com.fieldops.wifiinspect.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 归档截图范围计算（1.19.0）。
 *
 * 重点钉两件事：
 * 1. 起点是卡片左/右边界 + 顶部锚点（1.26.0 起为「网络测试」标题行顶部）、
 *    底边是结论底边 + 8dp，**不参考上方其它卡片的坐标**（上方卡片只通过锚点整体平移）；
 * 2. 越出可视区 / 宽高为 0 一律返回 null（宁可提示滚动，不截半张错图）。
 */
class CaptureGeometryTest {

    @Test
    fun `范围从卡片起点往下量到结论底边加留白`() {
        val frame = CaptureGeometry.frame(
            cardLeft = 30f,
            cardTop = 100f,
            cardRight = 1050f,
            cardBottom = 1600f,
            dataBottom = 500f,
            bottomPadPx = 24f
        )
        assertEquals(30f, frame.left)
        assertEquals(100f, frame.top)
        assertEquals(1050f, frame.right)
        assertEquals(524f, frame.bottom)
        assertEquals(1020f, frame.width)
        assertEquals(424f, frame.height)
    }

    @Test
    fun `上方卡片移动只改起点加法一致 不影响范围高度`() {
        val a = CaptureGeometry.frame(0f, 100f, 1000f, 1500f, 500f, 20f)
        val b = CaptureGeometry.frame(0f, 300f, 1000f, 1900f, 700f, 20f)
        assertEquals(a.height, b.height)
        assertEquals(200f, b.top - a.top)
        assertEquals(720f, b.bottom)
    }

    @Test
    fun `结论底边超出卡片底时收在卡片底边`() {
        val frame = CaptureGeometry.frame(0f, 100f, 1000f, 520f, 510f, 24f)
        assertEquals(520f, frame.bottom)
    }

    @Test
    fun `裁剪框完整落在 View 内才返回像素框`() {
        val frame = CaptureGeometry.frame(30f, 100f, 1050f, 1600f, 500f, 24f)
        val crop = CaptureGeometry.crop(frame, viewWidth = 1080, viewHeight = 1920)
        assertNotNull(crop)
        assertEquals(30, crop!!.left)
        assertEquals(100, crop.top)
        assertEquals(1020, crop.width)
        assertEquals(424, crop.height)
    }

    @Test
    fun `超出屏幕或尺寸为零时不截`() {
        val normal = CaptureGeometry.frame(30f, 100f, 1050f, 1600f, 500f, 24f)
        // 底部超出 View（卡片没完整露出）
        assertNull(CaptureGeometry.crop(normal, viewWidth = 1080, viewHeight = 500))
        // 起点在屏幕外（比如还没滚上来）
        assertNull(CaptureGeometry.crop(CaptureGeometry.frame(30f, -20f, 1050f, 1600f, 500f, 24f), 1080, 1920))
        // 右边界超出
        assertNull(CaptureGeometry.crop(CaptureGeometry.frame(30f, 100f, 1200f, 1600f, 500f, 24f), 1080, 1920))
        // 宽 / 高为零
        assertNull(CaptureGeometry.crop(CaptureGeometry.frame(30f, 100f, 30f, 1600f, 500f, 24f), 1080, 1920))
        assertNull(CaptureGeometry.crop(CaptureGeometry.frame(30f, 100f, 1050f, 100f, 100f, 0f), 1080, 1920))
    }

    @Test
    fun `View 尺寸无效时返回空`() {
        val frame = CaptureGeometry.frame(0f, 0f, 100f, 100f, 50f, 8f)
        assertNull(CaptureGeometry.crop(frame, viewWidth = 0, viewHeight = 1920))
        assertNull(CaptureGeometry.crop(frame, viewWidth = 1080, viewHeight = 0))
    }
}
