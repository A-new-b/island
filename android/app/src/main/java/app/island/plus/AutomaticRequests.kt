package app.island.plus

/** A callback per HTTP call. Cancellation may release only this call's pre-send reservation. */
internal fun interface RequestCharge {
    fun reserve()
    fun abandonUnsent() {}
}

/** A return to an existing screen or a second profile must never create a second daily request. */
internal object AutomaticRequests {
    fun dailyAllowed(s: IslandState, today: String, hasKey: Boolean): Boolean {
        val p = s.profile
        if (!s.real || !s.automatic || !hasKey || s.tab != 0 ||
            p.previous != null || p.relatedReturn != null ||
            p.home.index > 0 || p.home.offset > 0 || p.home.opened.isNotBlank() ||
            p.homeSearch != null || p.query.isNotBlank()) return false
        // Versions up to V10 stored this date in each profile. Retain compatibility.
        return listOf("live-manual", "live-learn").none { s.profiles[it]?.lastAuto == today }
    }

    suspend fun committed(checkpoint: IslandState, save: suspend (IslandState) -> Boolean, active: () -> Boolean): Boolean =
        checkpoint.real && checkpoint.automatic && save(checkpoint) && active()
}
