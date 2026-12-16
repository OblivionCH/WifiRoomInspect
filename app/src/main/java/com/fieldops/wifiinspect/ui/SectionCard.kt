package com.fieldops.wifiinspect.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.fieldops.wifiinspect.ui.theme.AppStyle

/**
 * 详情页的统一卡片容器：外面一行标题，里面一张卡片。
 *
 * 三块内容（网络连接 / 网络测试 / 已归档）都用它，标题字号、卡片圆角、
 * 内边距、描边深浅才能完全一致。1.4.x 之前「网络测试」自己画了一套
 * 13sp 内部标题 + 12dp 内边距，和另外两块并排看是歪的。
 *
 * @param modifier 作用在最外层 Column 上，需要整块截图或测量时从这里挂
 */
@Composable
internal fun SectionCard(
    title: String,
    modifier: Modifier = Modifier,
    /** 1.26.0：挂在标题行上的修饰符（截图范围要对齐「网络测试」标题行起点）。 */
    titleModifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val scheme = MaterialTheme.colorScheme

    Column(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(
            Modifier.fillMaxWidth().then(titleModifier).padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 1.19.0：标题左侧加 3dp 主色竖条，三块卡片扫一眼就能定位分界。
            // 它在归档截图的裁剪范围内（标题行在起点下方），样式已和截图口径一起确认
            Box(
                Modifier
                    .width(3.dp)
                    .height(14.dp)
                    .clip(RoundedCornerShape(1.5.dp))
                    .background(scheme.primary)
            )
            Spacer(Modifier.width(7.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = scheme.onBackground
            )
            Spacer(Modifier.weight(1f))
            if (trailing != null) trailing()
        }
        Spacer(Modifier.height(8.dp))
        Surface(
            shape = AppStyle.CardShape,
            color = scheme.surface,
            border = AppStyle.cardBorder(),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(16.dp), content = content)
        }
    }
}

/**
 * 铺满可用空间、内容居中的容器。
 *
 * 列表页的「加载中 / 空清单 / 出错重试」三种占位都用它 —— 三处如果各写一遍
 * `Box(fillMaxSize, contentAlignment = Center)`，字号和间距一定会飘。
 */
@Composable
internal fun CenterBox(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }
}
