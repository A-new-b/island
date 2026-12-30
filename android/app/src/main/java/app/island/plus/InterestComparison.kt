package app.island.plus

import kotlin.random.Random

/**
 * Replay only the local ranking step. Neither ordering can recover works never returned by search.
 * Use a neutral tie order so the previous on-screen ordering cannot favor either variant.
 */
data class InterestComparison(
    val count: Int, val a: List<Work>, val b: List<Work>, val importedFirst: Boolean
) {
    val changed: Boolean get() = a.map { it.id } != b.map { it.id }

    companion object {
        const val POOL = 36
        const val TAKE = 3

        fun prepare(p: Profile, random: Random = Random.Default): InterestComparison {
            val common = p.feed.asSequence()
                .filter { !it.demo && p.accepts(it) && it.id !in p.hidden }.distinctBy { it.id }
                .take(POOL).toList().sortedBy { it.id }
            // Keep the same exclusions (including original works), feedback and other weights.
            val baseline = p.rank(common, auto = true, includeInterestBonus = false)
            val withInterests = p.rank(common, auto = true)
            val first = random.nextBoolean()
            return InterestComparison(baseline.size,
                (if (first) withInterests else baseline).take(TAKE),
                (if (first) baseline else withInterests).take(TAKE), first)
        }
    }
}
