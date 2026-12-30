package app.island.plus

import org.junit.Assert.*
import org.junit.Test

class TutorialTest {
    private val fresh = IslandState().seeded()

    private fun open(state: IslandState = fresh, clean: Boolean = true, hasKey: Boolean = false,
                     restoring: Boolean = false, occupied: Boolean = false) =
        Tutorial.offer(state, clean, hasKey, restoring, occupied)

    @Test fun onlyAnUnusedFreshInstallOffersTheTutorialAutomatically() {
        assertTrue(Tutorial.cleanInstall(true, 10, 10))
        assertFalse(Tutorial.cleanInstall(false, 10, 10))
        assertFalse(Tutorial.cleanInstall(true, 10, 11))
        assertFalse(Tutorial.cleanInstall(true, 0, 0))
        assertTrue(open()!!.firstRun)
        assertNull(open(clean = false))
        assertNull(open(hasKey = true))
        assertNull(open(restoring = true))
        assertNull(open(occupied = true))
        assertNull(open(fresh.copy(tab = 2)))
        assertNull(open(fresh.copy(real = true)))
        assertNull(open(fresh.copy(automatic = true)))
    }

    @Test fun backFromSampleViewerReturnsToSelectedWorkBeforeLeavingThatPage() {
        val first = open()!!
        assertEquals("B站", first.sample.source)
        assertNull(first.back())
        val chosen = first.copy(programming = true)
        val trip = chosen.next()!!.copy(trip = Tutorial.Trip.AWAY)
        assertEquals("GitHub", trip.sample.source)
        val back = trip.back()!!
        assertEquals(Tutorial.Trip.BACK, back.trip)
        assertEquals(chosen.sample.id, back.sample.id)
        assertEquals(Tutorial.Step.FIND, back.back()!!.step)
        assertTrue(back.back()!!.programming)
    }

    @Test fun completingOrSkippingPersistsWithoutChangingTheDemoOrItsBudget() {
        val first = open()!!
        val final = first.copy(programming = true).next()!!.next()!!.copy(keepWork = false).next()!!
        assertEquals(Tutorial.Step.START, final.step)
        assertNull(final.next())
        val changed = first.completed(fresh)
        assertEquals(changed, final.completed(fresh))
        assertEquals(fresh, changed.copy(tutorialSeen = false))
        val restored = LocalFormat.decode(LocalFormat.encode(changed))
        assertEquals(changed, restored)
        assertNull(open(restored))
        assertFalse(LocalFormat.decode(LocalFormat.encode(fresh)).tutorialSeen)
    }

    @Test fun replayCannotTouchEitherProfileOrTheSelectedWork() {
        val existing = fresh.copy(tab = 2, gull = true, real = true, auto = true, automatic = true,
            limit = 19, bookmarks = listOf(Demo.items.first().bookmark())).update(
            Profile(home = Anchor("work", 3, 37), messages = listOf(Line("文字", true)),
                query = "查找", autoClaimed = true, lastAuto = "2026-12-29"))
        val replay = Tutorial(false).copy(programming = true, keepWork = false)
        assertSame(existing, replay.completed(existing))
        assertSame(existing, replay.next()!!.completed(existing))
    }
}
