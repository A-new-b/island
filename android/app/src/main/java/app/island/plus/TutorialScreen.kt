package app.island.plus

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage

/** The controls in this window modify only the current exercise. The real list stays behind it. */
@Composable
internal fun TutorialScreen(guide: Tutorial, gull: Boolean, change: (Tutorial?) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val pet = if (gull) R.drawable.pet_gull else R.drawable.pet_cat
    val first = guide.step == Tutorial.Step.FIND
    val last = guide.step == Tutorial.Step.START
    val name = if (gull) "远航海鸥" else "守塔猫"
    val back = { change(guide.back()) }
    Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false,
        decorFitsSystemWindows = false, dismissOnClickOutside = false)) {
        Surface(Modifier.fillMaxSize().semantics { paneTitle = "新手教程" }, color = colors.background) {
            BoxWithConstraints(Modifier.safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
                val short = maxHeight < 500.dp
                Column(Modifier.widthIn(max = 560.dp).fillMaxSize().padding(horizontal = 20.dp)) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                        Image(painterResource(R.drawable.island_mark), null, Modifier.size(28.dp))
                        Text("新手教程", Modifier.padding(start = 8.dp).weight(1f), fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleMedium)
                        Text("${guide.step.ordinal + 1} / ${Tutorial.Step.entries.size}", color = colors.primary,
                            style = MaterialTheme.typography.labelLarge)
                        TextButton(onClick = { change(null) }) { Text(if (guide.firstRun) "跳过" else "关闭") }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Tutorial.Step.entries.forEach {
                            Box(Modifier.weight(1f).height(4.dp).clip(CircleShape)
                                .background(if (it <= guide.step) colors.primary else colors.outlineVariant))
                        }
                    }
                    key(guide.step) {
                        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                            .padding(vertical = if (short) 10.dp else 18.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            val title = when (guide.step) {
                                Tutorial.Step.FIND -> "今天想看什么？"
                                Tutorial.Step.RETURN -> "看完，点我回岛"
                                Tutorial.Step.INTERESTS -> "只留下喜欢的"
                                Tutorial.Step.START -> if (guide.firstRun) "先从演示逛起" else "按自己的节奏看"
                            }
                            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                                .background(colors.primaryContainer)) {
                                AsyncImage("file:///android_asset/isle.webp", null, Modifier.matchParentSize(),
                                    contentScale = ContentScale.Crop)
                                val fog = if (gull) Color(0xFFE3F3FF) else Color(0xFFE6F3EB)
                                Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                                    0f to fog, .45f to fog.copy(alpha = .95f), 1f to fog.copy(alpha = .03f))))
                                Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 72.dp,
                                    top = if (short) 10.dp else 21.dp, bottom = if (short) 10.dp else 21.dp)) {
                                    Text(name + "陪你练一遍", color = colors.primary, fontWeight = FontWeight.SemiBold,
                                        style = MaterialTheme.typography.labelLarge)
                                    Text(title, Modifier.padding(vertical = 5.dp).semantics { heading() },
                                        fontSize = if (LocalCompact.current) 21.sp else 24.sp, lineHeight = 31.sp,
                                        color = colors.onPrimaryContainer, fontWeight = FontWeight.Bold)
                                    Text("本地练习 · 不用密钥", style = MaterialTheme.typography.bodySmall)
                                }
                                Image(painterResource(pet), null, Modifier.align(Alignment.BottomEnd)
                                    .padding(9.dp).size(62.dp))
                            }
                            when (guide.step) {
                                Tutorial.Step.FIND -> {
                                    Text("点「找作品」，说出想看的和想避开的。选个例子试试。")
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        FilterChip(!guide.programming, { change(guide.copy(programming = false)) },
                                            { Text("户外摄影") })
                                        FilterChip(guide.programming, { change(guide.copy(programming = true)) },
                                            { Text("编程入门") })
                                    }
                                    TutorialCard {
                                        Text(if (guide.programming) "“想学安卓开发，找个能跟着做的开源项目。”"
                                            else "“想看徒步拍照的过程，先不看器材评测。”",
                                            color = colors.primary, fontWeight = FontWeight.SemiBold)
                                        ExampleWork(guide)
                                    }
                                    Note("放大镜只搜当前列表。演示选集里的例子都在手机上。")
                                }
                                Tutorial.Step.RETURN -> {
                                    Text("点作品去原应用或网页。回来的时候，点屏幕边上的小伙伴。")
                                    TutorialCard {
                                        if (guide.trip == Tutorial.Trip.AWAY) {
                                            Text("正在模拟看原作", fontWeight = FontWeight.Bold)
                                            Box(Modifier.fillMaxWidth().height(125.dp).clip(RoundedCornerShape(16.dp))) {
                                                AsyncImage("file:///android_asset/${guide.sample.photo}.jpg", null,
                                                    Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                                                Image(painterResource(pet), "点伙伴回岛",
                                                    Modifier.align(Alignment.CenterEnd).padding(end = 6.dp)
                                                        .size(64.dp).clip(CircleShape).background(Color.White)
                                                        .clickable { change(guide.copy(trip = Tutorial.Trip.BACK)) })
                                            }
                                            Note("试着点右边的" + name + "。")
                                        } else {
                                            ExampleWork(guide)
                                            if (guide.trip == Tutorial.Trip.BACK) {
                                                Text("回来了，还是刚才这张卡。", color = colors.primary,
                                                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                                            }
                                            OutlinedButton(onClick = { change(guide.copy(trip = Tutorial.Trip.AWAY)) }) {
                                                Text(if (guide.trip == Tutorial.Trip.BACK) "再练一次" else "模拟打开作品")
                                            }
                                        }
                                    }
                                    Note("实际使用时，在「偏好」打开「回岛悬浮窗」并授权。没有浮窗也能从最近任务切回。原作打不开，点卡片上的「…」换种方式。")
                                }
                                Tutorial.Step.INTERESTS -> {
                                    Text("从原应用分享给孤岛，或去「收藏 → 导入兴趣」粘贴链接。确认前，先去掉不想学的词。")
                                    TutorialCard {
                                        Text("练习一下 · 不保存", style = MaterialTheme.typography.labelLarge,
                                            color = colors.primary)
                                        Text("假设你只想保留摄影，试着取消工作资料。")
                                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                            .background(colors.secondaryContainer).padding(horizontal = 12.dp, vertical = 11.dp),
                                            verticalAlignment = Alignment.CenterVertically) {
                                            Icon(Icons.Rounded.CheckCircle, null, tint = colors.primary)
                                            Text("摄影", Modifier.padding(start = 10.dp))
                                        }
                                        FilterChip(guide.keepWork, { change(guide.copy(keepWork = !guide.keepWork)) },
                                            { Text("工作资料") }, leadingIcon = if (guide.keepWork) {
                                                { Icon(Icons.Rounded.Check, null, Modifier.size(17.dp)) }
                                            } else null)
                                        Text(if (guide.keepWork) "将保留 2 个词" else "只留下了摄影。真实导入时还能整批撤销。",
                                            color = colors.primary, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                                    }
                                    Note("确认后只影响真实「自动学习」档。想从其中一条出发，点「找相似」，再选同平台或跨平台。")
                                }
                                Tutorial.Step.START -> {
                                    TutorialCard {
                                        GuideTip(Icons.Rounded.Explore, "自己掌舵", "按你的要求和主动反馈找作品。")
                                        GuideTip(Icons.Rounded.AutoAwesome, "自动学习", "参考岛内行为和确认的兴趣。两个档案共用收藏，聊天和偏好分开。")
                                    }
                                    TutorialCard {
                                        GuideTip(Icons.Rounded.Tune, "想用真实推荐？",
                                            "到「偏好 → AI 设置」选服务，填入对应的密钥，点「启用」设为常用。火雨是独立第三方，使用时会收到请求内容。")
                                        Note("自动推荐默认关闭，与自动学习分开。各服务共用每日限额，默认 30 次，可以调整。模型和联网搜索可能收费。")
                                        Note("音频转写只用百炼，每次开始前单独确认。想用其他服务处理文字，可以先启用百炼，再切换常用服务。")
                                    }
                                    TutorialCard {
                                        GuideTip(Icons.Rounded.Bookmark, "想找回一条作品？",
                                            "点卡片书签快速收藏，长按选文件夹。外出点伙伴旁的星星，保存从孤岛打开的那一条。")
                                        Note("在「收藏」里，手动收藏夹共用。两个档案各有历史和 AI 收藏夹，历史默认保留 30 天。点「整理」后就能按主题找回原作。历史到期，AI 资料仍保留，可单独删除。")
                                    }
                                    Note("点顶部「字幕 → 双语练习」试着拖动字幕。想重练，去「偏好 → 新手教程」。练习不会改变兴趣和收藏。")
                                }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(vertical = if (short) 6.dp else 12.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (!first) TextButton(onClick = { change(guide.copy(trip = Tutorial.Trip.READY).back()) }) {
                            Text("上一步")
                        }
                        Button(onClick = { change(guide.next()) }, modifier = Modifier.weight(1f).heightIn(min = 50.dp)) {
                            Text(if (!last) "下一步" else if (guide.firstRun) "开始逛孤岛" else "结束练习",
                                fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TutorialCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(21.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
private fun ExampleWork(guide: Tutorial) {
    val work = guide.sample
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        AsyncImage("file:///android_asset/${work.photo}.jpg", null,
            Modifier.size(78.dp, 76.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
        Column(Modifier.weight(1f)) {
            Text(work.source + " · " + work.topic, style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary)
            Text(work.title, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun GuideTip(icon: ImageVector, title: String, detail: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, fontWeight = FontWeight.Bold)
            Note(detail)
        }
    }
}

@Composable
private fun Note(text: String) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
}
