package app.island.plus

import app.island.plus.OverlayFavorite.Result
import org.junit.Assert.assertEquals
import org.junit.Test

class OverlayFavoriteActionTest {
    @Test fun aSecondTapNeverTogglesTheWorkOff() {
        var calls = 0
        val favorite = OverlayFavorite("摄影", { calls > 0 }) { calls++ }
        assertEquals(Result.ADDED, favorite.add())
        assertEquals(Result.ALREADY_SAVED, favorite.add())
        assertEquals(1, calls)
    }

    @Test fun alreadySavedWorkDoesNotWrite() {
        val favorite = OverlayFavorite("摄影", { true }) { throw AssertionError("unexpected write") }
        assertEquals(Result.ALREADY_SAVED, favorite.add())
    }

    @Test fun staleOrRejectedBindingCannotClaimSuccess() {
        val stale = OverlayFavorite("摄影", { error("profile gone") }) { throw AssertionError("unexpected write") }
        assertEquals(Result.UNAVAILABLE, stale.add())
        assertEquals(Result.UNAVAILABLE, OverlayFavorite("摄影", { false }) {}.add())
        assertEquals(Result.UNAVAILABLE, OverlayFavorite("摄影", { false }) { error("write rejected") }.add())
    }
}
