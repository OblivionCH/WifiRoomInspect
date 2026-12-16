package com.fieldops.wifiinspect.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fieldops.wifiinspect.ui.theme.AppStyle

/**
 * 顶部栏（主色底）上的两种动作样式，1.19.0 起学校和班级两页共用：
 *
 * - [TopBarPill]：半透明底胶囊、无描边（导出 / 状态图 / 检查更新）；
 * - [TopBarText]：只有白字（管理 / 小结）。
 *
 * 之前一页是「描边按钮 + 文字按钮」，另一页是「裸文字 + 文字按钮」，两页
 * 像两个 App。统一之后按钮数量没变，但视觉权重降下来了，不会再和校名抢注意力。
 * 保留文字不换纯图标 —— 现场戴手套 / 隔远看，图标认不出。
 *
 * 1.26.0：[compact] 小号版（高 28dp / 11sp / 内边距 8dp），给班级列表顶部
 * 「管理 / 导出 / 状态图」三个并排动作统一用，腾出位置放版本号。
 */
@Composable
internal fun TopBarPill(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = MaterialTheme.colorScheme.onPrimary,
    compact: Boolean = false
) {
    val alpha = if (enabled) 0.16f else 0.08f
    Box(
        modifier = modifier
            .height(if (compact) AppStyle.BarControlCompactHeight else AppStyle.BarControlHeight)
            .clip(AppStyle.PillShape)
            .background(color.copy(alpha = alpha))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = if (compact) 8.dp else 11.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = color.copy(alpha = if (enabled) 1f else 0.55f),
            fontSize = if (compact) 11.sp else 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}

@Composable
internal fun TopBarText(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = MaterialTheme.colorScheme.onPrimary
) {
    Box(
        modifier = modifier
            .height(AppStyle.BarControlHeight)
            .clip(RoundedCornerShape(50))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = color.copy(alpha = if (enabled) 1f else 0.5f),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}
