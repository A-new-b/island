package app.island.plus

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy

@Composable
internal fun AccessDialog(vm: IslandViewModel) {
    var selected by remember { mutableStateOf(vm.state.provider) }
    Dialog(
        onDismissRequest = { if (!vm.configuring) vm.access = false },
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn,
            usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Surface(
            Modifier.windowInsetsPadding(WindowInsets.safeDrawing).widthIn(max = 480.dp)
                .fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            shape = RoundedCornerShape(24.dp)
        ) {
            // Replace the entire editor, including text-field state, when the destination changes.
            key(selected) { ServiceEditor(vm, selected) { selected = it } }
        }
    }
}

@Composable
private fun ServiceEditor(vm: IslandViewModel, provider: AiProvider, select: (AiProvider) -> Unit) {
    val s = vm.state
    val active = s.real && s.provider == provider
    val configured = vm.hasProvider(provider)
    val remembered = vm.isRemembered(provider)
    val fixed = provider == AiProvider.BAILIAN
    val busy = vm.configuring
    val captionsBusy = vm.captions.busy
    val colors = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    var secret by remember { mutableStateOf("") }
    var keep by remember { mutableStateOf(remembered) }
    var model by remember { mutableStateOf(if (fixed) provider.defaultModel else vm.modelFor(provider)) }
    var automatic by remember { mutableStateOf(active && configured && s.automatic) }
    var limit by remember { mutableStateOf(s.limit.toString()) }
    var clear by remember { mutableStateOf(false) }
    val count = limit.toIntOrNull()?.takeIf { it in 1..999 }
    val modelId = model.trim().ifBlank { provider.defaultModel }
    val validModel = provider.validModel(modelId)
    val ready = !busy && !captionsBusy && count != null && validModel && (configured || secret.isNotBlank())

    Column {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("AI 设置", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold)
                IconButton(onClick = { vm.access = false }, enabled = !busy) {
                    Icon(Icons.Rounded.Close, "关闭设置")
                }
            }
            Text("点「启用」设为常用服务，用于聊天、找作品、AI 归类、问答和字幕文字处理。",
                style = MaterialTheme.typography.bodyMedium)
            ServicePicker(vm, provider) {
                focus.clearFocus()
                select(it)
            }
            if (provider == AiProvider.HUOYU) {
                Text("火雨是独立第三方，会接收请求内容和密钥。请只填火雨提供的密钥。",
                    Modifier.fillMaxWidth().background(colors.errorContainer, RoundedCornerShape(12.dp)).padding(12.dp),
                    style = MaterialTheme.typography.bodyMedium, color = colors.onErrorContainer)
            }
            SettingsHint("接收地址 · ${provider.host}")
            if (fixed) {
                Text("北京地域 · 固定模型 ${provider.defaultModel}", style = MaterialTheme.typography.bodyMedium)
            } else {
                OutlinedTextField(model, { model = it }, Modifier.fillMaxWidth(), enabled = !busy,
                    label = { Text("模型标识（ID）") }, singleLine = true, isError = !validModel,
                    placeholder = { Text(provider.defaultModel) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii))
                if (!validModel) Text("请核对模型标识。密钥请填在下方的密钥栏。", color = colors.error,
                    style = MaterialTheme.typography.bodySmall)
            }
            OutlinedTextField(secret, { secret = it }, Modifier.fillMaxWidth(), enabled = !busy,
                label = { Text(if (configured) "已设置密钥，留空沿用" else "${provider.label}密钥") },
                singleLine = true, visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).toggleable(keep, enabled = !busy, role = Role.Checkbox,
                    onValueChange = { keep = it }).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(keep, onCheckedChange = null, enabled = !busy)
                    Text("在本机加密保存密钥", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodySmall)
                }
                if (configured || remembered || active) {
                    TextButton(onClick = { focus.clearFocus(); clear = true }, enabled = !busy && !captionsBusy) {
                        Text("清除密钥", color = colors.error)
                    }
                }
            }
            SettingsHint("各服务的密钥独立使用，不勾选时仅本次运行有效。更换密钥后需重新开启 AI 收藏夹自动整理。切换服务会丢弃未保存的输入。本地演示保留已配置的服务。")
            HorizontalDivider(color = colors.outlineVariant)
            Text("用量与自动推荐", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            OutlinedTextField(limit, { if (it.length <= 3 && it.all(Char::isDigit)) limit = it },
                Modifier.fillMaxWidth(), enabled = !busy, singleLine = true, isError = count == null,
                label = { Text("每日 AI 请求上限（1–999）") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            SettingsHint("今天已用 ${vm.used} 次。两份档案和各服务共用限额。模型和联网搜索可能收费，实际费用以服务商账单为准。")
            Row(Modifier.fillMaxWidth().toggleable(automatic, enabled = !busy, role = Role.Switch,
                onValueChange = { automatic = it }), verticalAlignment = Alignment.CenterVertically) {
                Text("每天首开和上滑时自动推荐", Modifier.weight(1f).padding(end = 10.dp),
                    style = MaterialTheme.typography.bodyMedium)
                Switch(automatic, onCheckedChange = null, enabled = !busy)
            }
            if (automatic) SettingsHint("每天首次打开最多自动请求 1 次。滑到列表末尾时先看缓存，必要时预取一批。自动请求也计次。")
            HorizontalDivider(color = colors.outlineVariant)
            Text("会发送哪些内容？", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            SettingsHint("找作品会发送本次要求、偏好摘要和相关对话。闲聊默认带最近对话，用「新话题」开头可跳过。用「按我的偏好」开头才附带近期记忆。")
            SettingsHint("音频转写只用百炼，每次开始前单独确认。可先启用百炼，再切换常用服务。")
        }
        HorizontalDivider(color = colors.outlineVariant)
        if (captionsBusy) Text("请先结束字幕任务，再保存设置。", Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            style = MaterialTheme.typography.bodySmall, color = colors.primary)
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(enabled = !busy && !captionsBusy && count != null, modifier = Modifier.weight(1f), onClick = {
                vm.setAccess(s.provider, vm.modelFor(s.provider), "", vm.isRemembered(s.provider),
                    count ?: return@TextButton, false, live = false, clear = false)
            }) { Text("本地演示") }
            Button(enabled = ready, modifier = Modifier.weight(1f), onClick = {
                vm.setAccess(provider, modelId, secret, keep, count ?: return@Button, automatic,
                    live = true, clear = false)
            }) { Text(if (busy) "保存中…" else "启用") }
        }
    }
    if (clear) AlertDialog(
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        onDismissRequest = { clear = false },
        title = { Text("清除${provider.label}密钥？") },
        text = {
            Text((if (active) "将切回本地演示。" else "") + "只清除本机的这份密钥，其他服务、收藏和偏好都会保留。")
        },
        confirmButton = { TextButton(onClick = {
            clear = false
            secret = ""
            vm.setAccess(provider, vm.modelFor(provider), "", false, s.limit, false, live = false, clear = true)
        }) { Text("清除") } },
        dismissButton = { TextButton(onClick = { clear = false }) { Text("取消") } }
    )
}

@Composable
private fun ServicePicker(vm: IslandViewModel, selected: AiProvider, select: (AiProvider) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AiProvider.entries.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { item ->
                    val chosen = item == selected
                    val status = when {
                        !vm.hasProvider(item) -> "未设置"
                        vm.state.real && item == vm.state.provider -> "当前常用"
                        else -> "已配置"
                    }
                    Column(Modifier.weight(1f).clip(shape)
                        .background(if (chosen) colors.secondaryContainer else colors.surface)
                        .border(1.dp, if (chosen) colors.primary else colors.outlineVariant, shape)
                        .selectable(chosen, enabled = !vm.configuring, role = Role.RadioButton) {
                            if (!chosen) select(item)
                        }.heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text(item.label, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge,
                            color = if (chosen) colors.primary else colors.onSurface)
                        SettingsHint(if (item == AiProvider.HUOYU) "第三方 · $status" else status)
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsHint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
