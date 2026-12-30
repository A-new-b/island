package app.island.plus

import org.junit.Assert.*
import org.junit.Test

class CompanionTripTest {
    private val w = Demo.items[2]
    private val anchor = Anchor("@head", 0, 82, w.id)
    private val active = IslandState(auto = true).update(Profile(feed = listOf(w), home = anchor))
    private fun reload(s: IslandState) = LocalFormat.decode(LocalFormat.encode(s))

    @Test fun failedLaunchDoesNotMarkAsSeenOrTrainAndPreservesPosition() {
        val p = reload(active.afterLaunch(w, false)).profile
        assertEquals(anchor.copy(opened = ""), p.home)
        assertTrue(p.seen.isEmpty() && p.signals.isEmpty())
    }

    @Test fun repeatedSuccessfulLaunchAddsOnlyOneWeakSignal() {
        val state = active.afterLaunch(w, true).afterLaunch(w, true)
        val p = reload(state).profile
        assertEquals(setOf(w.id), p.seen)
        assertEquals(1, p.weights()[w.topic])
        assertEquals(anchor, p.home)
    }

    @Test fun chooserDoesNotPretendAnExternalWorkWasOpened() {
        assertEquals(active, active.afterLaunch(w, true, chooser = true))
        assertEquals(active, active.afterLaunch(Demo.items[1], true))
        val saved = active.copy(tab = 1).update(active.profile.copy(saved = anchor))
        assertEquals(saved, saved.afterLaunch(w, true))
    }

    @Test fun manualLaunchAndPausedLearningOnlyMarkSeen() {
        for (state in listOf(active.copy(auto = false).update(active.profile), active.update(active.profile.copy(paused = true)))) {
            val p = state.afterLaunch(w, true).profile
            assertTrue(p.signals.isEmpty())
            assertTrue(w.id in p.seen)
        }
    }

    @Test fun companionNamesTheVisibleWorkAndNeverUsesAnotherProfilesReason() {
        val text = CardExplanation.reply(w, active)
        assertTrue(w.title in text && w.reason in text && "本地选集" in text)
        assertNotEquals(text, CardExplanation.reply(w, active.copy(gull = true)))
        for (other in listOf(active.copy(auto = false), active.copy(real = true), active.copy(tab = 1),
                active.update(active.profile.copy(hidden = mapOf(w.id to w.title))))) {
            assertFalse(CardExplanation.reply(w, other).contains(w.reason))
        }
        val local = Line(text, false, local = true)
        assertTrue(reload(active.update(active.profile.copy(messages = listOf(local)))).profile.messages.single().local)
    }

    @Test fun explanationShortcutDoesNotHijackOtherQuestions() {
        assertTrue(CardExplanation.recognizes(" 为什么推荐这条？ "))
        assertTrue(CardExplanation.recognizes("为什么给我看这个"))
        assertFalse(CardExplanation.recognizes("为什么推荐这个模型而不是另一个？"))
        assertFalse(CardExplanation.recognizes("换个方向"))
    }
}
