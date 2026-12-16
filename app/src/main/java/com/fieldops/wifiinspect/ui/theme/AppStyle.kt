package com.fieldops.wifiinspect.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * 统一的圆角、描边、控件高度（1.19.0）。
 *
 * 以前学校卡 14dp、`SectionCard` 16dp、格子 10dp，描边有的用 `outlineVariant`、
 * 有的用 `outline 18%`，并排看总觉得 '差一点'。收敛成一套常量之后，新加界面
 * 直接引这里，不用再各处写死数字。
 *
 * 描边统一 `outline.copy(alpha = 0.18)`，深色 0.30（浅色下 0.18 才有边，深色下
 * 0.18 几乎看不见，卡片会和背景糊成一片）。
 */
internal object AppStyle {

    /** 外层卡片（学校卡 / 详情页 SectionCard / 弹窗外壳）。 */
    val CardShape = RoundedCornerShape(16.dp)

    /** 卡片里的内嵌块（指标区、模板选项、小结文本框）。 */
    val InsetShape = RoundedCornerShape(12.dp)

    /** 班级格子 / 小色块。 */
    val TileShape = RoundedCornerShape(10.dp)

    /** 胶囊（顶部按钮、日期胶囊、状态标签）。 */
    val PillShape = RoundedCornerShape(50)

    /** 顶部栏按钮 / 胶囊的统一高度。 */
    val BarControlHeight = 32.dp

    /** 1.26.0：班级列表顶部三个动作（管理 / 导出 / 状态图）的小号胶囊高度。 */
    val BarControlCompactHeight = 28.dp

    /** 卡片统一描边（浅色 18% / 深色 30%）。 */
    @Composable
    fun cardBorder(): BorderStroke = BorderStroke(1.dp, cardBorderColor())

    @Composable
    fun cardBorderColor(): Color {
        val alpha = if (isSystemInDarkTheme()) 0.30f else 0.18f
        return MaterialTheme.colorScheme.outline.copy(alpha = alpha)
    }
}
