package app.island.plus

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Voluntary, local exercise. Choices stay in this dialog, even when the user is learning. */
@Composable
internal fun InterestComparisonDialog(profile: Profile, close: () -> Unit) {
    val result by produceState<InterestComparison?>(null, profile) {
        value = withContext(Dispatchers.Default) { InterestComparison.prepare(profile) }
    }
    val snapshot = result
    var vote by remember(snapshot) { mutableStateOf<String?>(null) }
    val reveal = vote != null
    AlertDialog(
        onDismissRequest = close,
        title = { Text(if (reveal) "对比结果" else "哪组更想点开？") },
        text = {
            when {
                snapshot == null -> CircularProgressIndicator(Modifier.size(24.dp))
                snapshot.count < 2 -> Text("还没有两条能对比的作品。等自动学习档有了更多真实推荐再来试试。")
                !snapshot.changed -> Text("对比了 ${snapshot.count} 条，参考导入兴趣前后，前 ${snapshot.a.size} 条和顺序都一样。这个结果只针对当前列表。")
                else -> key(reveal) {
                    val with = if (snapshot.importedFirst) "A" else "B"
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (reveal) {
                            Text("你的选择 · $vote", fontWeight = FontWeight.Bold)
                            Text("$with 组参考了已导入的兴趣，另一组保留了相同的行为偏好和排除条件。")
                            Text("只比较本机排序。选择不会改变推荐，也不会被保存或上传。", style = MaterialTheme.typography.bodySmall)
                        } else {
                            Text("同样的 ${snapshot.count} 条作品，比较两种顺序的前 ${snapshot.a.size} 条。只在本机计算，不用 AI 次数。")
                        }
                        Group("A", snapshot.a)
                        Group("B", snapshot.b)
                        if (!reveal) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                for (name in listOf("A 组", "B 组")) {
                                    Button({ vote = name }, Modifier.weight(1f)) { Text("选 $name") }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                for (name in listOf("差不多", "都不想看")) {
                                    TextButton({ vote = name }, Modifier.weight(1f),
                                        contentPadding = PaddingValues(horizontal = 2.dp)) { Text(name) }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(if (reveal) "完成" else "返回") } }
    )
}

@Composable
private fun Group(label: String, items: List<Work>) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().background(colors.surface, RoundedCornerShape(14.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("$label 组", fontWeight = FontWeight.Bold, color = colors.primary)
        items.forEachIndexed { i, w ->
            Text("${i + 1}. ${w.title}  ·  ${w.source}", style = MaterialTheme.typography.bodyMedium)
        }
    }
}
