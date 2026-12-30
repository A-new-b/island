package app.island.plus

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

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
            if (mode == "cache") require(n in setOf(2, 6, 60, 294))
            else require(n in setOf(6, 60, 300))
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
                    "cache" -> {
                        check(vault.load() == null)
                        IslandDb.get(ctx).clearAllTables()
                        val works = data.map { it.copy(demo = false) }
                        val extra = works.first().let { sample ->
                            List(6) { i -> sample.copy(url = "https://sample.example.org/new/$i",
                                title = "缓存${i + 1} · ${sample.title}") }
                        }
                        val start = if (n == 2) Anchor() else Anchor(works[n - 2].id, n - 1)
                        val profile = Profile(feed = works, home = start, reserve = extra, batch = 1)
                        dao.put(LocalFormat.encode(IslandState(real = true).update(profile)))
                        val ms = CacheProbe(this@PilotRunner).measure(works, extra, count.used())
                        report.putString("cache_draw_ms", ms.toString())
                        report.putString("cache_results", "unchanged_before_release,added_six,no_charge,no_key")
                    }
                    "oversize" -> {
                        // Model an old version that stored a whole profile in one oversized SQLite row.
                        IslandDb.get(ctx).clearAllTables()
                        val longLine = "胶片摄影📷".repeat(156_000)
                        val huge = demo.copy(messages = listOf(Line(longLine, true)), home = Anchor(data[4].id, 5, 93))
                        val row = Snapshot("sample-manual", Json.encodeToString(huge))
                        check(row.payload.toByteArray().size > 2 * 1024 * 1024)
                        dao.put(listOf(row))
                        check(dao.readable().single().body == null)
                        val first = dao.all()
                        check(LocalFormat.decode(first).profile == huge)
                        check(dao.readable().all { it.body != null })
                        check(first.size > 5 && first.all { it.payload.toByteArray().size <= 524288 })
                        val second = dao.all()
                        check(second.toSet() == first.toSet() && LocalFormat.decode(second).profile == huge)
                        IslandDb.get(ctx).clearAllTables()
                        // Even oversized, unreadable old data must not be overwritten by a default profile.
                        dao.put(listOf(row.copy(payload = row.payload.dropLast(1))))
                        check(runCatching { dao.all() }.isFailure)
                        check(dao.readable().single().body == null)
                        IslandDb.get(ctx).clearAllTables()
                    }
                    "capacity" -> {
                        check(vault.load() == null)
                        IslandDb.get(ctx).clearAllTables()
                        val seeds = (1..239).map { i ->
                            InterestSeed("fixture:$i", "本地测试 $i", "文字", tags = listOf("测试主题"))
                        }
                        val old = seeds.chunked(100).mapIndexed { i, rows ->
                            InterestBatch("fixture$i", 1704067200000L + i * 86400000L, rows)
                        }.reversed()
                        val simulated = IslandState(tab = 2).seeded().withImports(old)
                        dao.put(LocalFormat.encode(simulated))
                        check(LocalFormat.decode(dao.all()).learning.interests.sumOf { it.items.size } == 239)
                    }
                    "comparison" -> {
                        check(vault.load() == null)
                        IslandDb.get(ctx).clearAllTables()
                        val topics = listOf("阅读", "编程", "生活", "手作", "摄影", "旅行")
                        val works = data.take(6).mapIndexed { i, w ->
                            w.copy(demo = false, title = "本地测试 ${i + 1} · ${topics[i]}",
                                topic = topics[i], style = "体验", reason = "仅用于验证本机排序")
                        }
                        val seed = InterestSeed("import:one", "摄影素材", "文字", tags = listOf("摄影"))
                        val p = Profile(feed = works, wish = "", interests = listOf(InterestBatch("one", 1L, listOf(seed))))
                        check(InterestComparison.prepare(p).changed)
                        val simulated = IslandState(real = true, auto = true, tab = 2).update(p)
                        dao.put(LocalFormat.encode(simulated))
                        check(LocalFormat.decode(dao.all()).profile == p)
                    }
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
            val origin = e.stackTrace.firstOrNull { it.className.contains("PilotRunner") || it.className.contains("CacheProbe") }
            report.putString("failure", e.javaClass.simpleName + "@" + origin?.fileName + "#" + origin?.lineNumber)
            finish(Activity.RESULT_CANCELED, report)
        }
    }
}
