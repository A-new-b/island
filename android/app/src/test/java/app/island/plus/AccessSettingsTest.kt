package app.island.plus

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AccessSettingsTest {
    private val start = IslandState(real = true, automatic = true, limit = 30, tab = 2)
        .update(Profile(query = "保留这次查询"))

    @Test fun updateDisablesAutoAndPreservesTheExistingProfileBeforeTouchingTheKey() = runBlocking {
        var disk = start
        var shown = start
        var stored = 0
        val result = AccessSettings.apply(start, 12, true, false, false,
            { disk = LocalFormat.decode(LocalFormat.encode(it)); stored++; true }, { shown = it }) {
            assertEquals(disk, shown)
            assertFalse(disk.real || disk.automatic)
            assertEquals(12, disk.limit)
        }
        assertEquals(AccessSettings.Outcome.SAVED, result)
        assertTrue(disk.real && !disk.automatic)
        assertEquals(start.profile, disk.profile)
        assertEquals(2, stored)
    }

    @Test fun storageFailureCannotEnableTheNewKeyButDoesNotBlockErasure() = runBlocking {
        val result = AccessSettings.apply(start, 10, true, true, false,
            { false }, { fail("must not acknowledge a failed write") }) { fail("credential must not change") }
        assertEquals(AccessSettings.Outcome.UNCHANGED, result)
        var erased = false
        val cleared = AccessSettings.apply(start, 10, false, false, true,
            { false }, { assertFalse(it.real || it.automatic) }) { erased = true }
        assertTrue(erased)
        assertEquals(AccessSettings.Outcome.CREDENTIAL_CLEARED, cleared)
    }

    @Test fun enablingFailureAndKeystoreFailureBothLeaveTheEngineParked() = runBlocking {
        var disk = start
        var visible = start
        val result = AccessSettings.apply(start, 5, true, true, false,
            { if (!it.real) disk = it; !it.real }, { visible = it }) {}
        assertEquals(AccessSettings.Outcome.STOPPED, result)
        assertEquals(visible, disk)
        assertFalse(disk.real || disk.automatic)
        val call = runCatching { AccessSettings.apply(start, 5, true, true, false,
            { disk = it; true }, { visible = it }) { error("keystore failure") } }
        assertTrue(call.isFailure)
        assertEquals(visible, disk)
        assertFalse(disk.real || disk.automatic)
    }
}
