package app.island.plus

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class AutomaticRequestsTest {
    private val today = "2026-12-30"
    private val live = IslandState(real = true, automatic = true).update(Profile())

    @Test fun oneDailyOpeningAcrossProfilesAndCompanions() {
        assertTrue(AutomaticRequests.dailyAllowed(live, today, true))
        val manual = live.update(live.profile.copy(lastAuto = today))
        val learning = LocalFormat.decode(LocalFormat.encode(manual.copy(auto = true, gull = true)))
        assertFalse(AutomaticRequests.dailyAllowed(learning, today, true))
        assertTrue(AutomaticRequests.dailyAllowed(learning, "2026-12-31", true))
        val learned = live.copy(auto = true).update(Profile(lastAuto = today)).copy(auto = false)
        assertFalse(AutomaticRequests.dailyAllowed(learned, today, true))
        assertTrue(AutomaticRequests.dailyAllowed(live.copy(profiles = mapOf("sample-manual" to Profile(lastAuto = today))), today, true))
    }

    @Test fun explicitRestorationAndDisabledSettingsBeatAnUnusedDay() {
        val blocked = listOf(live.copy(tab = 1), live.copy(automatic = false), live.copy(real = false),
            live.update(Profile(home = Anchor(index = 1))), live.update(Profile(homeSearch = "")),
            live.update(Profile(home = Anchor(opened = "https://example.org/post"))),
            live.update(Profile(query = "摄影")), live.update(Profile(previous = ReturnList.from(Profile()))),
            live.update(Profile(relatedReturn = RelatedReturn(Demo.items, Anchor(), "全部"))))
        for (s in blocked) assertFalse(AutomaticRequests.dailyAllowed(s, today, true))
        assertFalse(AutomaticRequests.dailyAllowed(live, today, false))
    }

    @Test fun noAutomaticDispatchBeforeCommitOrAfterCancellation() = runBlocking {
        val save = CompletableDeferred<Boolean>()
        var actions = 0
        var active = true
        val waiting = async(start = CoroutineStart.UNDISPATCHED) {
            if (AutomaticRequests.committed(live, { save.await() }) { active }) actions++
        }
        assertEquals(0, actions)
        active = false
        save.complete(true)
        waiting.await()
        assertEquals(0, actions)
        assertFalse(AutomaticRequests.committed(live, { false }) { true })
        assertFalse(AutomaticRequests.committed(live.copy(automatic = false), { error("no write") }) { true })
        val approved = live.update(Profile(autoClaimed = true))
        assertTrue(AutomaticRequests.committed(approved, { it.profile.autoClaimed }) { true })
    }
}
