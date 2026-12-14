package com.fieldops.wifiinspect.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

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
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    // 深色下 0.18 的描边几乎看不见，卡片会和背景糊成一片
    val borderAlpha = if (isSystemInDarkTheme()) 0.30f else 0.18f

    Column(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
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
            shape = RoundedCornerShape(16.dp),
            color = scheme.surface,
            border = BorderStroke(1.dp, scheme.outline.copy(alpha = borderAlpha)),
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
