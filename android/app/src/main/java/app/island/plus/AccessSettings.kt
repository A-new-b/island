package app.island.plus

/** Park the engine before changing a credential. If the process ends between writes, automatic
 * calls remain disabled. No secret is part of an IslandState or passed to the snapshot writer. */
internal object AccessSettings {
    enum class Outcome { SAVED, UNCHANGED, STOPPED, CREDENTIAL_CLEARED }

    suspend fun apply(
        before: IslandState, limit: Int, live: Boolean, automatic: Boolean, clear: Boolean,
        persist: suspend (IslandState) -> Boolean, show: (IslandState) -> Unit, replaceKey: suspend () -> Unit
    ): Outcome {
        val parked = before.copy(real = false, automatic = false, tab = 0, limit = limit.coerceIn(1, 999)).seeded()
        val stored = persist(parked)
        // Even with a full database a user may still be able to remove the local credential.
        if (!stored && !clear) return Outcome.UNCHANGED
        show(parked)
        replaceKey()
        if (!stored) return Outcome.CREDENTIAL_CLEARED
        if (!live || clear) return Outcome.SAVED
        val selected = parked.copy(real = true, automatic = automatic)
        if (!persist(selected)) return Outcome.STOPPED
        show(selected)
        return Outcome.SAVED
    }
}
