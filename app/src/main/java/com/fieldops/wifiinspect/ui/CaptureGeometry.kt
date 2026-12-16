package com.fieldops.wifiinspect.ui

import kotlin.math.roundToInt

/**
 * 归档截图的范围计算（纯函数，有单测）。
 *
 * 1.19.0 起坐标全部用**根布局局部坐标**（`boundsInRoot`），不再混用窗口坐标：
 * 截图是把 View 画进 Bitmap（`view.draw(Canvas)`），画布原点是 View 自己的左上角；
 * 而 `boundsInWindow()` 给的是窗口坐标，中间要经过 `getLocationInWindow` 换算。
 * edge-to-edge / 状态栏 / 窗口偏移一旦让两者差一点，裁出来的图就整体往下（或上）
 * 偏 —— 以前「归档截图往下偏移」的根子就在这里。现在起点和终点都用同一套
 * 根坐标，画布和坐标天然对齐，不再需要换算。
 *
 * 锚定方式是「先定起点，再往下量」：
 * - 起点 = 网络测试卡片左上角 + **标题行顶部**（1.26.0 起上边界单独取标题行顶部，
 *   画面从「网络测试」这一行开始，不再带卡片外框上方那条留白 / 上一张卡片的尾巴；
 *   上方卡片改高改矮仍不影响它）；
 * - 终点 = 结论框底边 + 8dp 留白，且不超过卡片底边（按钮不进图）。
 */
internal object CaptureGeometry {

    /** 浮点像素的截图范围（根坐标）。 */
    data class Frame(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float
    ) {
        val width: Float get() = right - left
        val height: Float get() = bottom - top
    }

    /** 取整后的裁剪框（像素）。 */
    data class Crop(val left: Int, val top: Int, val width: Int, val height: Int)

    /**
     * 起点取卡片左 / 右边界和传入的顶部锚点 [cardTop]（1.26.0 起传「网络测试」
     * 标题行顶部），底边取「结论底边 + [bottomPadPx]」，但不超出卡片底边；
     * 不合法的输入收成零高度 / 零宽度。
     */
    fun frame(
        cardLeft: Float,
        cardTop: Float,
        cardRight: Float,
        cardBottom: Float,
        dataBottom: Float,
        bottomPadPx: Float
    ): Frame {
        val right = if (cardRight > cardLeft) cardRight else cardLeft
        val wantedBottom = minOf(dataBottom + bottomPadPx, cardBottom)
        val bottom = if (wantedBottom > cardTop) wantedBottom else cardTop
        return Frame(cardLeft, cardTop, right, bottom)
    }

    /**
     * 把 [frame] 取整成像素裁剪框。
     *
     * 只要有一条边落在 View 可见范围之外（卡片没完整显示，或宽高为 0）就返回 null ——
     * 宁可提示用户把卡片滚进屏幕中间，也不截一张错图。
     */
    fun crop(frame: Frame, viewWidth: Int, viewHeight: Int): Crop? {
        if (viewWidth <= 0 || viewHeight <= 0) return null
        if (frame.width <= 0f || frame.height <= 0f) return null
        if (frame.left < 0f || frame.top < 0f) return null
        if (frame.right > viewWidth || frame.bottom > viewHeight) return null

        val left = frame.left.roundToInt().coerceIn(0, viewWidth - 1)
        val top = frame.top.roundToInt().coerceIn(0, viewHeight - 1)
        val right = frame.right.roundToInt().coerceIn(left + 1, viewWidth)
        val bottom = frame.bottom.roundToInt().coerceIn(top + 1, viewHeight)
        return Crop(left, top, right - left, bottom - top)
    }
}
