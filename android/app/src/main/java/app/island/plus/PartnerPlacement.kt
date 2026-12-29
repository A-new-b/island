package app.island.plus

/** Choose the nearest place that leaves the card action rows accessible on either edge. */
internal object PartnerPlacement {
    fun top(preferred: Int, range: Int, size: Int, occupied: List<IntRange>): Int {
        val y = preferred.coerceIn(0, range)
        fun clear(at: Int) = occupied.none { at < it.last && at + size > it.first }
        if (clear(y)) return y
        return occupied.asSequence().flatMap { sequenceOf(it.last, it.first - size) }
            .filter { it in 0..range && clear(it) }
            .minByOrNull { kotlin.math.abs(it - y) } ?: y
    }
}
