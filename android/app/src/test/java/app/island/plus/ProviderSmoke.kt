package app.island.plus

import kotlinx.coroutines.runBlocking
import kotlin.system.exitProcess

/**
 * Optional live check. Deliberately not a JUnit test. With an explicit provider and task
 * it consumes a credential on stdin, uses only synthetic titles and reports counts.
 * The default build and the installed app never execute this entry point.
 */
object ProviderSmoke {
    @JvmStatic fun main(args: Array<String>) {
        val provider = AiProvider.valueOf(args[0])
        require(provider == AiProvider.DEEPSEEK || provider == AiProvider.HUOYU)
        require(args[1] == "library" || args[1] == "web" || args[1] == "caption")
        val token = System.`in`.bufferedReader().readLine().trim()
        val session = AiSession(provider, provider.defaultModel, token)
        var calls = 0
        fun charge() = RequestCharge { calls++ }
        var step = "start"
        try {
            runBlocking {
                when (args[1]) {
                    "library" -> {
                        val works = listOf(
                            Work("https://www.youtube.com/watch?v=abc00000001", "街拍时如何利用雨后的橱窗倒影", "摄影", "", "雨天外景构图练习", "lake"),
                            Work("https://www.youtube.com/watch?v=abc00000002", "街拍时如何利用傍晚的车灯", "摄影", "", "夜间街头摄影", "lake"),
                            Work("https://github.com/fictional-fixture/sample-ledger", "用 Kotlin 写一本记账本", "编程", "", "学习数据持久化", "pc")
                        )
                        step = "organize"
                        val rows = KnowledgeEngine.organize(session, works, emptyList(), charge())
                        check(rows.size == 3 && rows.all { it.tags.size >= 2 && it.topics.isNotEmpty() })
                        println("${provider.name} entries=${rows.size} tags=${rows.sumOf { it.tags.size }} sharedTopic=${rows[0].topics.intersect(rows[1].topics.toSet()).isNotEmpty()}")
                        step = "ask"
                        val answer = KnowledgeEngine.ask(session, "上次哪条作品讲了橱窗倒影？", rows, charge())
                        check(answer.sources.map { it.id } == listOf(works.first().id))
                        check(answer.text.isNotBlank())
                        println("${provider.name} correctSource=true calls=$calls")
                    }
                    "web" -> {
                        step = "search"
                        val list = AiText.search(session, "只找 GitHub 上 Android 官方 Now in Android 示例仓库",
                            "", "GitHub", emptyList(), null, charge())
                        check(list.any { it.id.equals("gh:android/nowinandroid", true) })
                        println("${provider.name} verifiedProject=true cards=${list.size} calls=$calls")
                    }
                    "caption" -> {
                        step = "translate"
                        val source = listOf(CaptionCue(0, 2200, "Keep the camera level."))
                        val cue = CaptionAI.translate(token, charge(), source, "中文", session).single()
                        check(cue.translation.any { it in '一'..'龥' } && cue.startMs == 0L && cue.endMs == 2200L)
                        println("${provider.name} chineseCaption=true timingPreserved=true calls=$calls")
                    }
                }
            }
        } catch (e: Throwable) {
            val type = when (e) {
                is NoSources -> "no-sources"
                is IllegalStateException -> "assertion"
                is java.io.IOException -> if (e.message.orEmpty().contains("无法连接")) "network" else "protocol"
                else -> e.javaClass.simpleName
            }
            println("${provider.name} failedStep=$step type=$type calls=$calls")
            exitProcess(1)
        }
        exitProcess(0)
    }
}
