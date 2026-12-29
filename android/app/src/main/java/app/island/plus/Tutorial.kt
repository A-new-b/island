package app.island.plus

/** Local exercises. No request, recommendation, permission or history object is reachable here. */
internal data class Tutorial(
    val firstRun: Boolean,
    val step: Step = Step.FIND,
    val programming: Boolean = false,
    val trip: Trip = Trip.READY,
    val keepWork: Boolean = true
) {
    enum class Step { FIND, RETURN, INTERESTS, START }
    enum class Trip { READY, AWAY, BACK }

    fun next(): Tutorial? = Step.entries.getOrNull(step.ordinal + 1)?.let { copy(step = it) }
    fun back(): Tutorial? = if (step == Step.RETURN && trip == Trip.AWAY) copy(trip = Trip.BACK)
        else Step.entries.getOrNull(step.ordinal - 1)?.let { copy(step = it) }

    val sample: Work get() = if (programming) Demo.items.first { it.source == "GitHub" }
        else Demo.items.first { it.source == "B站" && it.topic == "摄影" }

    fun completed(state: IslandState): IslandState =
        if (firstRun && !state.tutorialSeen) state.copy(tutorialSeen = true) else state

    companion object {
        fun cleanInstall(emptyStore: Boolean, installed: Long, updated: Long) =
            emptyStore && installed > 0 && installed == updated

        fun offer(state: IslandState, cleanInstall: Boolean, hasKey: Boolean, restoring: Boolean,
                  occupied: Boolean): Tutorial? {
            if (!cleanInstall || restoring || occupied || hasKey || state.tutorialSeen ||
                state.real || state.automatic || state.tab != 0 || state.profile.relatedReturn != null) return null
            return Tutorial(firstRun = true)
        }
    }
}
