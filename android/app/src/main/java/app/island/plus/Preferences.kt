package app.island.plus

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

private enum class PreferencePanel { Rules, Memory, Feedback, Learning }

@Composable
fun Preferences(
    s: IslandState, used: Int, hasKey: Boolean, permission: Boolean,
    onProfile: (Profile) -> Unit, onSwitch: () -> Unit, onGull: () -> Unit,
    onQuiet: () -> Unit, onOverlay: (Boolean) -> Unit, onAccess: () -> Unit, onChat: () -> Unit,
    notifications: Boolean, onNotification: () -> Unit, onImport: () -> Unit, onTutorial: () -> Unit
) {
    val p = s.profile
    val colors = MaterialTheme.colorScheme
    var panel by rememberSaveable(s.slot) { mutableStateOf<PreferencePanel?>(null) }
    val close = { panel = null }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        PreferenceSection {
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                SectionTitle("推荐档案", Modifier.weight(1f))
                TextButton(onClick = onTutorial) {
                    Icon(Icons.Rounded.AutoStories, null, Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("新手教程")
                }
            }
            ChoicePair("自己掌舵", "自动学习", s.auto, onSwitch)
            Text(
                when {
                    !s.auto -> "只按你的要求和主动反馈推荐。两档共用收藏。"
                    p.paused -> "学习已暂停，已有兴趣仍会影响推荐。"
                    else -> "结合本档操作和对话调整推荐。两档共用收藏。"
                },
                Modifier.padding(top = 10.dp, bottom = 8.dp),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant
            )
            HorizontalDivider(color = colors.outlineVariant)
            PreferenceLink(Icons.Rounded.Tune, "想看与避开", "编辑") { panel = PreferencePanel.Rules }
            val imported = s.learning.interests.size
            PreferenceLink(Icons.Rounded.Bookmarks, "导入兴趣",
                if (imported == 0) "仅真实自动档" else "真实自动档 · 已导入 $imported 批", onImport)
            PreferenceLink(Icons.Rounded.BookmarkBorder, "记住的事", "${p.memories.size} 条") {
                panel = PreferencePanel.Memory
            }
            PreferenceLink(Icons.Rounded.VisibilityOff, "反馈记录", "隐藏 ${p.hidden.size} · 少看 ${p.less.size}") {
                panel = PreferencePanel.Feedback
            }
            if (s.auto) {
                val status = if (p.paused) "已暂停" else "学习中"
                PreferenceLink(Icons.Rounded.Insights, "学习记录", "$status · ${p.weights().size} 个行为话题") {
                    panel = PreferencePanel.Learning
                }
            }
        }
        PreferenceSection {
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                SectionTitle("岛上伙伴", Modifier.weight(1f))
                Text("切换伙伴会保留对话", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            ChoicePair("守塔猫", "远航海鸥", s.gull, onGull, R.drawable.pet_cat, R.drawable.pet_gull)
            Spacer(Modifier.height(4.dp))
            PreferenceSwitch("收起伙伴", s.quiet, "隐藏岛内伙伴，减少动态效果") { onQuiet() }
            HorizontalDivider(color = colors.outlineVariant)
            PreferenceSwitch(
                "回岛悬浮窗", s.overlay,
                when {
                    !s.overlay -> "未开启 · 开启后，可在其他应用点伙伴回原卡"
                    !permission -> "未生效 · 等待系统授权，可从最近任务回岛"
                    else -> "已开启 · 打开作品后，轻点伙伴回原卡"
                },
                onOverlay
            )
            if (s.overlay && !permission) {
                TextButton(onClick = { onOverlay(true) }, modifier = Modifier.fillMaxWidth()) {
                    Text("前往系统设置授权")
                }
            }
            if (s.overlay && permission) {
                Text(
                    if (notifications) "外出时也可点回岛通知。若系统拦截，可从最近任务切回。"
                    else "通知可作为备用入口。跳过也能用悬浮窗和最近任务。",
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 6.dp)
                )
                if (!notifications) TextButton(onClick = onNotification) { Text("允许回岛通知（可选）") }
            }
        }
        PreferenceSection {
            val remaining = (s.limit - used).coerceAtLeast(0)
            val status = when {
                !s.real && !hasKey -> "本地演示 · 选择服务"
                !s.real -> "本地演示 · 已配置${s.provider.label}"
                !hasKey -> "${s.provider.label} · 请补填密钥"
                else -> "${s.provider.label} · 今日剩余 $remaining / ${s.limit} 次"
            }
            PreferenceLink(Icons.Rounded.AutoAwesome, "AI 设置", status, onAccess)
        }
    }

    key(s.slot) {
        when (panel) {
            PreferencePanel.Rules -> EditPreferences(p, onProfile, close)
            PreferencePanel.Memory -> MemoryPanel(p, onProfile, close) { close(); onChat() }
            PreferencePanel.Feedback -> FeedbackPanel(p, onProfile, close)
            PreferencePanel.Learning -> if (s.auto) LearningPanel(p, s.real, onProfile, close) else Unit
            null -> Unit
        }
    }
}

@Composable
private fun PreferenceSection(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), content = content)
    }
}

@Composable
private fun SectionTitle(title: String, modifier: Modifier) {
    Text(title, modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
}

@Composable
private fun ChoicePair(
    first: String, second: String, secondSelected: Boolean, onChange: () -> Unit,
    firstPicture: Int? = null, secondPicture: Int? = null
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(first, second).forEachIndexed { index, label ->
            val selected = (index == 1) == secondSelected
            val picture = if (index == 1) secondPicture else firstPicture
            Row(
                Modifier.weight(1f).clip(shape)
                    .background(if (selected) colors.secondaryContainer else colors.background)
                    .border(1.dp, if (selected) colors.primary else colors.outlineVariant, shape)
                    .selectable(selected, role = Role.RadioButton) { if (!selected) onChange() }
                    .heightIn(min = 48.dp).padding(6.dp),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically
            ) {
                if (picture != null) {
                    Image(painterResource(picture), null, Modifier.size(40.dp))
                    Spacer(Modifier.width(6.dp))
                } else if (selected) {
                    Icon(Icons.Rounded.Check, null, Modifier.size(18.dp), tint = colors.primary)
                    Spacer(Modifier.width(4.dp))
                }
                Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                    color = if (selected) colors.primary else colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun PreferenceLink(icon: ImageVector, label: String, value: String, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = colors.primary)
        Spacer(Modifier.width(10.dp))
        if (LocalCompact.current) {
            Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                Text(label, style = MaterialTheme.typography.bodyMedium)
                Text(value, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        } else {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(value, Modifier.weight(1.6f), textAlign = TextAlign.End, color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
    }
}

@Composable
private fun PreferenceSwitch(title: String, checked: Boolean, note: String, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 56.dp).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun EditPreferences(p: Profile, save: (Profile) -> Unit, close: () -> Unit) {
    var wish by rememberSaveable { mutableStateOf(p.wish) }
    var avoid by rememberSaveable { mutableStateOf(p.avoid) }
    val unsafe = PrivateText.suspect(wish) || PrivateText.suspect(avoid)
    val valid = wish.length <= 200 && avoid.length <= 160 && !unsafe
    AlertDialog(
        onDismissRequest = close,
        title = { Text("想看与避开") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("仅修改当前档案，下次推荐时生效。")
                if (unsafe) Text("偏好里可能含有密钥，请删去后再保存。", color = MaterialTheme.colorScheme.error)
                OutlinedTextField(
                    value = wish, onValueChange = { wish = it }, label = { Text("我想看") },
                    placeholder = { Text("例如，摄影师在街头寻找光线的过程") },
                    supportingText = { Text("${wish.length} / 200") },
                    isError = wish.length > 200, modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 5
                )
                OutlinedTextField(
                    value = avoid, onValueChange = { avoid = it }, label = { Text("希望避开") },
                    placeholder = { Text("例如，器材导购、标题党") },
                    supportingText = { Text("用顿号分隔关键词　${avoid.length} / 160") },
                    isError = avoid.length > 160, modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 4
                )
            }
        },
        confirmButton = {
            Button(enabled = valid, onClick = {
                save(p.copy(wish = wish.trim(), avoid = avoid.trim(), exhausted = false))
                close()
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = close) { Text("取消") } }
    )
}

@Composable
private fun RecordRow(title: String, action: String, detail: String? = null, onAction: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall)
        }
        TextButton(onClick = onAction, modifier = Modifier.semantics {
            contentDescription = "$action，${title.take(36)}"
        }) { Text(action) }
    }
}

@Composable
private fun MemoryPanel(p: Profile, save: (Profile) -> Unit, close: () -> Unit, chat: () -> Unit) {
    AlertDialog(
        onDismissRequest = close, title = { Text("记住的事") },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                item {
                    Text(if (p.memories.isEmpty()) "还没有记住的事。和伙伴聊天时，点「记为长期偏好」可保留这条要求。"
                else "两位伙伴共用本档记忆。找作品会参考近期记忆，闲聊时可用「按我的偏好」开头。删除记忆会保留原对话。")
                }
                items(p.memories.asReversed()) { memory ->
                    RecordRow(memory, "删除") { save(p.copy(memories = p.memories - memory)) }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("完成") } },
        dismissButton = { TextButton(onClick = chat) { Text("去对话") } }
    )
}

@Composable
private fun FeedbackPanel(p: Profile, save: (Profile) -> Unit, close: () -> Unit) {
    AlertDialog(
        onDismissRequest = close, title = { Text("反馈记录") },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                if (p.hidden.isEmpty() && p.less.isEmpty()) {
                    item { Text("这里可以恢复你隐藏的作品和选择少看的表达。") }
                }
                if (p.hidden.isNotEmpty()) {
                    item { SectionTitle("隐藏的作品", Modifier.padding(vertical = 4.dp)) }
                    items(p.hidden.entries.toList().asReversed()) { (id, title) ->
                        RecordRow(title, "恢复") {
                            save(p.copy(
                                hidden = p.hidden - id, exhausted = false,
                                signals = p.signals.filterNot { it.kind == "隐藏" && it.work == id }
                            ))
                        }
                    }
                }
                if (p.less.isNotEmpty()) {
                    item { SectionTitle("少看的表达", Modifier.padding(vertical = 4.dp)) }
                    items(p.less.toList().asReversed()) { style ->
                        RecordRow(style, "恢复") {
                            save(p.copy(
                                less = p.less - style, exhausted = false,
                                signals = p.signals.filterNot { it.kind == "少看" && it.work == style }
                            ))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("完成") } }
    )
}

private fun Int.signedScore() = if (this > 0) "+$this" else toString()

@Composable
private fun LearningPanel(p: Profile, live: Boolean, save: (Profile) -> Unit, close: () -> Unit) {
    var comparing by remember { mutableStateOf(false) }
    if (comparing && live && p.interests.isNotEmpty()) {
        InterestComparisonDialog(p) { comparing = false }
        return
    }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    if (confirmClear) {
        val cancel = { confirmClear = false }
        AlertDialog(
            onDismissRequest = cancel, title = { Text("清空学习记录？") },
            text = { Text("删除本档全部话题分数和 ${p.interests.size} 批导入记录，无法撤销。收藏、记忆、偏好和主动反馈保留。") },
            confirmButton = {
                TextButton(onClick = {
                    save(p.copy(signals = emptyList(), interests = emptyList(), reserve = emptyList(),
                        previous = p.previous?.copy(reserve = emptyList())))
                    cancel()
                }) { Text("确认清空", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = cancel) { Text("取消") } }
        )
        return
    }

    val grouped = p.signals.groupBy { it.topic }
    val topics = p.weights().entries.sortedByDescending { it.value }
    AlertDialog(
        onDismissRequest = close, title = { Text("学习记录") },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                item {
                    PreferenceSwitch("暂停学习", p.paused, "暂停后不再记录新行为，保留已有分数。") {
                        save(p.copy(paused = it))
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text(
                        if (topics.isEmpty()) "暂时没有行为分数。这里只记录你在本档的操作。"
                        else "分数越高，作品越靠前。每个话题的分数在 −10 到 +10 之间，明确要求优先。",
                        Modifier.padding(vertical = 10.dp), style = MaterialTheme.typography.bodySmall
                    )
                }
                if (live && p.interests.isNotEmpty()) item {
                    OutlinedButton(onClick = { comparing = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("对比兴趣排序 · 免次数")
                    }
                    Text("已确认的兴趣词 · ${InterestRules.terms(p.interests).joinToString("、")}。可在「导入兴趣」里整批撤销。",
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 12.dp))
                }
                items(topics, key = { it.key }) { (topic, score) ->
                    val sources = grouped.getValue(topic).groupBy { it.kind }.entries.joinToString(" · ") { (kind, events) ->
                        "$kind ${events.size} 次（${events.sumOf { it.weight }.signedScore()}）"
                    }
                    RecordRow("$topic　${score.signedScore()}", "删除", sources) {
                        save(p.copy(signals = p.signals.filterNot { it.topic == topic }))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("完成") } },
        dismissButton = {
            TextButton(enabled = topics.isNotEmpty() || p.interests.isNotEmpty(), onClick = { confirmClear = true }) { Text("清空学习记录") }
        }
    )
}
