package app.island.plus

import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AllowanceTest {
    private class MemoryLedger : Allowance.Ledger {
        val entries = mutableMapOf<LocalDate, Int>()
        var writable = true

        override fun read(day: LocalDate): Int = entries[day] ?: 0

        override fun write(day: LocalDate, count: Int): Boolean {
            if (!writable) return false
            entries[day] = count
            return true
        }
    }

    private val ledger = MemoryLedger()
    private var day = LocalDate.of(2026, 12, 31)
    private val allowance = Allowance(ledger) { day }

    @Test
    fun sharedBudgetSurvivesRecreationAndStopsAtThirty() {
        repeat(30) { assertTrue(allowance.reserve(30)) }
        val recreated = Allowance(ledger) { day }
        assertEquals(30, recreated.used())
        assertFalse(recreated.reserve(30))
        recreated.charge(30).abandonUnsent() // No reservation after a restart.
        assertEquals(30, allowance.used())
    }

    @Test
    fun changingLimitDoesNotEraseEarlierUsage() {
        assertFalse(allowance.reserve(0))
        assertFalse(allowance.reserve(-1))
        repeat(3) { assertTrue(allowance.reserve(30)) }
        assertFalse(allowance.reserve(2))
        assertFalse(allowance.reserve(3))
        assertTrue(allowance.reserve(4))
        assertEquals(4, allowance.used())
    }

    @Test
    fun duplicateCancellationCannotRefundAnotherDispatch() {
        val pending = allowance.charge(2)
        pending.abandonUnsent()
        assertTrue(allowance.reserve(2)) // Sent, even if a timeout follows.
        pending.reserve()
        pending.abandonUnsent()
        pending.abandonUnsent()
        assertEquals(1, allowance.used())
        assertTrue(allowance.reserve(2))
        assertFalse(allowance.reserve(2))
    }

    @Test
    fun changingLocalDateRestoresTheCorrectCounter() {
        val original = day
        assertTrue(allowance.reserve(1))
        day = day.plusDays(1)
        assertEquals(0, allowance.used())
        repeat(2) { assertTrue(allowance.reserve(2)) }
        day = original
        assertEquals(1, allowance.used())
        assertFalse(allowance.reserve(1))
    }

    @Test
    fun cancellationAfterMidnightOnlyAffectsItsOriginalDay() {
        val original = day
        val pending = allowance.charge(30)
        pending.reserve()
        day = day.plusDays(1)
        val other = Allowance(ledger) { day }
        assertTrue(other.reserve(30))
        pending.abandonUnsent()
        assertEquals(1, allowance.used())
        assertEquals(0, ledger.read(original))
    }

    @Test
    fun concurrentReservationsCannotReleaseSomeoneElsesSlot() {
        val first = allowance.charge(3)
        val second = allowance.charge(3)
        first.reserve()
        second.reserve()
        assertTrue(allowance.reserve(3))
        val refused = allowance.charge(3)
        assertTrue(runCatching { refused.reserve() }.isFailure)
        refused.abandonUnsent()
        assertEquals(3, allowance.used())
        second.abandonUnsent()
        assertEquals(2, allowance.used())
        first.abandonUnsent()
        second.abandonUnsent()
        assertEquals(1, allowance.used())
        assertTrue(runCatching { first.reserve() }.isFailure)
    }

    @Test
    fun simultaneousChatAndFeedCanOnlyTakeOneRemainingSlot() {
        repeat(29) { assertTrue(allowance.reserve(30)) }
        val other = Allowance(ledger) { day }
        val pool = Executors.newFixedThreadPool(8)
        val start = CountDownLatch(1)
        try {
            val results = List(32) { index ->
                pool.submit<Boolean> {
                    start.await()
                    val client = if (index % 2 == 0) allowance else other
                    client.reserve(30)
                }
            }
            start.countDown()
            assertEquals(1, results.count { it.get(5, TimeUnit.SECONDS) })
            assertEquals(30, allowance.used())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test(expected = IllegalStateException::class)
    fun storageFailureCannotAuthorizeDispatch() {
        ledger.writable = false
        allowance.reserve(30)
    }

    @Test(expected = IllegalStateException::class)
    fun malformedUsageDoesNotSilentlyResetTheLimit() {
        ledger.entries[day] = -1
        allowance.reserve(30)
    }
}
