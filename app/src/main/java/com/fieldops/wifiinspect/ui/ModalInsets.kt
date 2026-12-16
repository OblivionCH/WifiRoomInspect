package com.fieldops.wifiinspect.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 全屏弹窗（Dialog）自己算安全边距（1.28.0）。
 *
 * 为什么不用 `statusBarsPadding()` / `navigationBarsPadding()` 直接了事：
 * 个别 ROM 在 Android 15 边到边下，Dialog 窗口拿到的系统栏 insets 可能是 0 ——
 * 这时 `navigationBarsPadding()` 也是 0，底部确认按钮又会被导航栏压住 / 看不见。
 * 这里先读系统栏 inset，读不到（0）就给一份保守兜底（上 28dp / 下 48dp），
 * 保证底部操作区永远留在屏幕安全范围内。
 */
internal data class ModalSafeInsets(val top: Dp, val bottom: Dp)

@Composable
internal fun rememberModalSafeInsets(): ModalSafeInsets {
    val density = LocalDensity.current
    val topPx = WindowInsets.statusBars.getBottom(density)
    val bottomPx = WindowInsets.navigationBars.getBottom(density)
    return ModalSafeInsets(
        top = with(density) { if (topPx > 0) topPx.toDp() else 28.dp },
        bottom = with(density) { if (bottomPx > 0) bottomPx.toDp() else 48.dp }
    )
}
