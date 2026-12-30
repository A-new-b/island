package app.island.plus

/** Prefer artwork or margins. On a text-only viewport the fixed chat button remains available. */
internal object PartnerPlacement {
    fun unobstructed(preferred: Int, range: Int, size: Int, occupied: List<IntRange>): Int {
        val y = top(preferred, range, size, occupied)
        return if (occupied.any { y < it.last && y + size > it.first }) -1 else y
    }

    fun top(preferred: Int, range: Int, size: Int, occupied: List<IntRange>): Int {
        val y = preferred.coerceIn(0, range)
        fun clear(at: Int) = occupied.none { at < it.last && at + size > it.first }
        if (clear(y)) return y
        return occupied.asSequence().flatMap { sequenceOf(it.last, it.first - size) }
            .filter { it in 0..range && clear(it) }
            .minByOrNull { kotlin.math.abs(it - y) } ?: y
    }
}
