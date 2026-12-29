package com.neko.neuecode.ui.screen.enrollment

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.neko.neuecode.ui.components.PanelShape

/**
 * 进入选课、还没有登录会话时的第一屏：说明这是实验性功能、适配到哪一步。
 * 勾选「我已了解」后才能去登录。
 */
@Composable
internal fun EnrollmentIntro(
    acknowledged: Boolean,
    onAcknowledgedChange: (Boolean) -> Unit,
    onLogin: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(
                    Icons.Outlined.Science,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(32.dp),
                )
                Column {
                    Text("这是一个实验性功能", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text(
                        "还在试验阶段，开始之前请花半分钟看完下面几条",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            IntroItem(
                icon = Icons.Outlined.CheckCircle,
                tint = Color(0xFF2E9D5B),
                title = "已适配：权重选课",
                body = "投权重、改权重、撤回和批量调整，都是按权重选课轮次做的。",
            )
            IntroItem(
                icon = Icons.Outlined.Block,
                tint = MaterialTheme.colorScheme.error,
                title = "未适配：抢选（先到先得）",
                body = "抢选轮次的选课和退课都没有做适配，请不要用 App 抢课，到选课官网操作。",
            )
            IntroItem(
                icon = Icons.Outlined.HelpOutline,
                tint = Color(0xFFE08A00),
                title = "未测试：非选课时间、非权重轮次",
                body = "在这些情况下进入，App 会有什么表现还没有测试过，可能看到空列表、报错或者不准确的数据。",
            )
            IntroItem(
                icon = Icons.Outlined.Lightbulb,
                tint = MaterialTheme.colorScheme.primary,
                title = "建议",
                body = "只在权重选课开放期间继续。App 里的每个操作都会真实提交到选课系统，最终结果以选课官网为准。",
            )
        }
        Surface(tonalElevation = 2.dp) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onAcknowledgedChange(!acknowledged) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = acknowledged, onCheckedChange = onAcknowledgedChange)
                    Text("我已了解以上内容", style = MaterialTheme.typography.bodyLarge)
                }
                Spacer(Modifier.height(4.dp))
                Button(onClick = onLogin, enabled = acknowledged, modifier = Modifier.fillMaxWidth()) {
                    Text("登录选课系统")
                }
            }
        }
    }
}

@Composable
private fun IntroItem(icon: ImageVector, tint: Color, title: String, body: String) {
    Surface(
        shape = PanelShape,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
