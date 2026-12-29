package app.island.plus

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import java.time.LocalDate
import kotlinx.coroutines.runBlocking

/** Side-loaded androidTest only. The dedicated debug package contains no personal data. */
class PilotRunner : Instrumentation() {
    private lateinit var options: Bundle
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        options = arguments ?: Bundle()
        start()
    }

    override fun onStart() {
        val report = Bundle()
        try {
            val ctx = targetContext
            require(ctx.packageName == "app.island.plus.fixture")
            val dao = IslandDb.get(ctx).snapshots()
            val vault = KeyVault(ctx)
            val count = Allowance(ctx)
            val mode = options.getString("mode")
            val n = options.getString("size")?.toIntOrNull() ?: 6
            require(n in setOf(6, 60, 300))
            val data = List(n) { i ->
                val item = Demo.items[i % Demo.items.size]
                item.copy(url = "https://sample.example.org/posts/${i + 1}", title = "样本${i + 1} · ${item.title}")
            }
            check(data.map { it.id }.toSet().size == n)
            val demo = Profile(feed = data, batch = n / 6, exhausted = true,
                messages = listOf(Line("历史问题", true), Line("历史回答", false)))
            val fake = "local-fixture-not-a-service-credential"
            runBlocking {
                when (mode) {
                    "feed" -> {
                        // The V4 upgrade check must run before the isolated fixture is reused.
                        val remembered = vault.load()
                        check(remembered == null || remembered == fake)
                        if (remembered == fake) vault.clear()
                        IslandDb.get(ctx).clearAllTables()
                        val s = IslandState(profiles = mapOf("sample-manual" to demo))
                        dao.put(LocalFormat.encode(s))
                        check(LocalFormat.decode(dao.all()).profile.feed.size == n)
                    }
                    "baseline" -> {
                        val live = Profile(wish = "试用档", avoid = "导购", paused = true,
                            signals = listOf(Signal("阅读", "收藏", 4)), memories = listOf("偏好纸书"))
                        val selected = demo.copy(home = Anchor(data[3].id, 4, 87), source = "博客",
                            savedSearch = "样本", lastAuto = LocalDate.now().toString())
                        val state = IslandState(gull = true, real = false, automatic = false, limit = 36,
                            bookmarks = listOf(data[3].bookmark()), profiles = mapOf(
                                "sample-manual" to selected,
                                "sample-learn" to Profile(wish = "本地自动"),
                                "live-manual" to Profile(wish = "真实手动"),
                                "live-learn" to live))
                        dao.put(LocalFormat.encode(state))
                        vault.save(fake)
                        val start = count.used()
                        check(start == 0)
                        repeat(3) { check(count.reserve(36)) }
                        check(count.used() == 3)
                    }
                    "verify" -> {
                        val got = LocalFormat.decode(dao.all())
                        val p = got.profile
                        check(got.gull && !got.real && !got.auto && !got.automatic && got.limit == 36)
                        check(got.bookmarks.single() == data[3].bookmark())
                        check(p.feed == data && p.source == "博客" && p.savedSearch == "样本")
                        check(p.home == Anchor(data[3].id, 4, 87))
                        check(p.messages == demo.messages)
                        check(got.profiles["sample-learn"]?.wish == "本地自动")
                        check(got.profiles["live-manual"]?.wish == "真实手动")
                        val auto = got.profiles.getValue("live-learn")
                        check(auto.paused && auto.wish == "试用档" && auto.avoid == "导购")
                        check(auto.memories == listOf("偏好纸书") && auto.signals.single().weight == 4)
                        check(count.used() == 3)
                        check(vault.load() == fake)
                        report.putString("checks", "four_profiles,bookmark,chat,filter,anchor,signals,limit,usage,keystore")
                    }
                    else -> error("Unknown fixture mode")
                }
            }
            report.putString("result", "PASS_$mode" + "_$n")
            finish(Activity.RESULT_OK, report)
        } catch (e: Exception) {
            report.putString("failure", e.javaClass.simpleName + "@" + e.stackTrace.firstOrNull { it.className.contains("PilotRunner") }?.lineNumber)
            finish(Activity.RESULT_CANCELED, report)
        }
    }
}
