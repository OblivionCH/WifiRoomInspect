package com.fieldops.wifiinspect.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fieldops.wifiinspect.data.SchoolEntry

/**
 * 校内「切学校」弹层：列表页标题（校名 ▾）点开就是它。
 *
 * 为什么放在标题上、而不是再开一个设置页：换学校是**和翻周次同级的日常动作**
 * （上午在附属中学测完，下午去本部），放标题上一步可达；藏进设置页，
 * 用户会以为 App 只认一所学校，另一所学校的数据就像丢了一样。
 *
 * 底部固定一行「管理学校」—— 切学校时最常见的补充动作是"那所新学校还没建"，
 * 有这个入口就不用先切过去再退回学校列表。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SchoolPickerSheet(
    schools: List<SchoolEntry>,
    currentId: String,
    onPick: (SchoolEntry) -> Unit,
    onManage: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scheme = MaterialTheme.colorScheme

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = scheme.surface
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp)
                .navigationBarsPadding()
        ) {
            Text(
                text = "切换到学校",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "每所学校的班级和巡检记录各存一份，切过去看到的就是那所学校自己的数据。",
                fontSize = 11.sp,
                color = scheme.onSurfaceVariant
            )
            Spacer(Modifier.height(10.dp))

            // 学校一般只有两三所，不用 LazyColumn；但也不能无限长 ——
            // 建了十几所时给个高度上限，允许滚
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                schools.forEach { school ->
                    SchoolRow(
                        school = school,
                        selected = school.id == currentId,
                        onClick = { onPick(school) }
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = scheme.outlineVariant)
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onManage)
                    .padding(vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "＋ 管理学校",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = scheme.primary,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "添加 / 改名 / 移除",
                    fontSize = 11.sp,
                    color = scheme.onSurfaceVariant
                )
                Spacer(Modifier.width(6.dp))
                Text("›", fontSize = 18.sp, color = scheme.primary)
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun SchoolRow(
    school: SchoolEntry,
    selected: Boolean,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) scheme.primary.copy(alpha = 0.10f) else scheme.surfaceVariant.copy(alpha = 0.35f))
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) scheme.primary else scheme.outlineVariant,
                shape = RoundedCornerShape(10.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = school.name,
            fontSize = 15.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) scheme.primary else scheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        if (selected) {
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(scheme.primary)
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Text("当前", fontSize = 10.sp, color = scheme.onPrimary)
            }
        }
    }
}
