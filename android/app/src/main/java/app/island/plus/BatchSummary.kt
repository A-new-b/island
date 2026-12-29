package app.island.plus

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun BatchSummary(ui: InterestUi, groups: List<TopicSelection.Group>, act: (InterestAction) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    val enabled = groups.filterNot { it.key in ui.excluded }
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth().clickable(enabled = !ui.busy, role = Role.Button,
        onClickLabel = "批量选词") { editing = true }, shape = RoundedCornerShape(20.dp), color = colors.secondaryContainer) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("保留 ${enabled.size} / ${groups.size} 个兴趣词", Modifier.weight(1f),
                    fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                Text("批量选词", style = MaterialTheme.typography.labelLarge, color = colors.primary)
                Spacer(Modifier.width(5.dp))
                Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, Modifier.size(17.dp), tint = colors.primary)
            }
            Text(enabled.take(5).joinToString("、") { it.label }.ifBlank { "点这里重新选择兴趣词" } +
                if (enabled.size > 5) " 等" else "", maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = colors.onSecondaryContainer, style = MaterialTheme.typography.bodyMedium)
            if (enabled.size > InterestRules.MAX_TERMS) Text("自动推荐最多参考 ${InterestRules.MAX_TERMS} 个不同的词，建议只留最想看的。",
                style = MaterialTheme.typography.bodySmall)
        }
    }
    if (editing) {
        var excluded by remember { mutableStateOf(ui.excluded) }
        val kept = groups.size - excluded.size
        val rows = TopicSelection.remaining(ui.preview, excluded)
        AlertDialog(onDismissRequest = { editing = false }, containerColor = colors.surface,
            title = { Text("批量选词") },
            text = {
                Column {
                    Text("取消勾选会从本次所有条目中去掉这个词。没有兴趣词的条目会跳过。",
                        style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("$kept 个词 · $rows 条", Modifier.weight(1f), fontWeight = FontWeight.SemiBold, color = colors.primary)
                        TextButton(onClick = { excluded = if (kept == groups.size) groups.map { it.key }.toSet() else emptySet() }) {
                            Text(if (kept == groups.size) "清空选择" else "恢复全部")
                        }
                    }
                    LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 360.dp)) {
                        items(groups, key = { it.key }) { group ->
                            val selected = group.key !in excluded
                            Row(Modifier.fillMaxWidth().toggleable(selected, role = Role.Checkbox) { checked ->
                                excluded = if (checked) excluded - group.key else excluded + group.key
                            }.heightIn(min = 48.dp).padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(selected, onCheckedChange = null)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(group.label, fontWeight = FontWeight.SemiBold,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(group.example, color = colors.onSurfaceVariant,
                                        style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Text("${group.count} 条", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                            }
                        }
                    }
                }
            }, confirmButton = {
                TextButton(onClick = { act(InterestAction.Topics(excluded)); editing = false }) { Text("更新预览") }
            }, dismissButton = { TextButton(onClick = { editing = false }) { Text("取消") } })
    }
}
