package app.island.plus

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun FolderPicker(vm: IslandViewModel, work: Work, close: () -> Unit) {
    val folders = vm.state.library.folders
    var selected by rememberSaveable(work.id) {
        mutableStateOf<List<String>>(folders.filterValues { work.id in it }.keys.toList())
    }
    // Keep new folders local until the whole selection is confirmed.
    var created by rememberSaveable(work.id) { mutableStateOf<List<String>>(emptyList()) }
    var adding by rememberSaveable(work.id) { mutableStateOf(false) }
    val names = created + folders.keys
    AlertDialog(onDismissRequest = close, containerColor = MaterialTheme.colorScheme.surface,
        title = { Text("选择收藏夹") },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Text(work.title, style = MaterialTheme.typography.titleSmall, maxLines = 2,
                    overflow = TextOverflow.Ellipsis)
                Text(if (selected.isEmpty()) "不选文件夹也会保留在「全部收藏」中。" else
                    "已选 " + selected.size + " 个收藏夹，两个档案共用。",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { adding = true }) {
                    Icon(Icons.Outlined.CreateNewFolder, null, Modifier.size(20.dp))
                    Text("  新建收藏夹")
                }
                names.forEach { name ->
                    val checked = name in selected
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                        .toggleable(checked, role = Role.Checkbox) {
                            selected = if (it) selected + name else selected - name
                        }.padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked, onCheckedChange = null)
                        Text(name, Modifier.weight(1f).padding(horizontal = 12.dp))
                        Text(folders[name]?.size?.toString() ?: "新建", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }, confirmButton = {
            Button(enabled = !vm.configuring, onClick = {
                val latest = vm.state
                if (selected.any { it !in created && it !in latest.library.folders }) {
                    vm.notifyUser("收藏夹已变动，请重新选择")
                    close()
                    return@Button
                }
                val withFolders = created.filter { it in selected }.fold(latest) { s, name -> s.createFolder(name) }
                vm.change(withFolders.assignFolders(work, selected.toSet()))
                vm.notifyUser(if (selected.isEmpty()) "已保留在全部收藏中" else "已放入 " + selected.size + " 个收藏夹")
                close()
            }) { Text("保存") }
        }, dismissButton = { TextButton(onClick = close) { Text("取消") } })
    if (adding) FolderNameDialog(names, null, { adding = false }) {
        created = listOf(it) + created
        selected = selected + it
        adding = false
    }
}

@Composable
internal fun FolderNameDialog(names: Collection<String>, original: String?, close: () -> Unit, save: (String) -> Unit) {
    var draft by rememberSaveable(original) { mutableStateOf(original.orEmpty()) }
    val name = draft.trim()
    val count = name.codePointCount(0, name.length)
    val issue = when {
        count > 40 -> "名称最多 40 个字符"
        name.any { it.isISOControl() || it == '\u2028' || it == '\u2029' } -> "名称不能包含换行或控制字符"
        names.any { it != original && it.equals(name, ignoreCase = true) } -> "已有同名收藏夹"
        else -> null
    }
    AlertDialog(onDismissRequest = close, containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(if (original == null) "新建收藏夹" else "重命名收藏夹") },
        text = {
            OutlinedTextField(draft, { draft = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("收藏夹名称") }, placeholder = { Text("例如，周末想看") },
                shape = RoundedCornerShape(14.dp), isError = issue != null,
                supportingText = { Text(issue ?: "$count / 40") })
        }, confirmButton = {
            Button(onClick = { save(name) }, enabled = name.isNotEmpty() && name != original && issue == null) {
                Text(if (original == null) "创建" else "保存")
            }
        }, dismissButton = { TextButton(onClick = close) { Text("取消") } })
}
