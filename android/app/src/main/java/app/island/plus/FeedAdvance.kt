package app.island.plus

/**
 * One instance per ViewModel, called on the main thread. Only a real list drag
 * starts an attempt. Saving a position, restoring it or observing idle cannot.
 */
class FeedAdvance {
    // Use the displayed batch revision, not the request counter (which changes on cancellation).
    data class Tail(
        val slot: String, val batch: Int, val workId: String,
        val source: String, val format: String, val topic: String, val query: String
    )

    // Discover uses index 0 for its header and 1..count for works. Exclude the footer.
    data class Sample(
        val tail: Tail, val count: Int, val firstIndex: Int, val offset: Int, val lastWorkIndex: Int
    ) {
        internal fun valid() = count > 0 && firstIndex in 0..count && offset >= 0 &&
            lastWorkIndex in firstIndex..count && tail.workId.isNotBlank() &&
            tail.slot.isNotBlank() && tail.batch >= 0
    }

    private val claimed = linkedSetOf<Tail>()
    private var start: Sample? = null

    /** Pass null if the displayed list is not eligible for continuation. */
    fun begin(sample: Sample?) {
        start = sample?.takeIf { it.valid() }
    }

    /** Cancel the gesture only. Returning to a previous tab must not reopen a claimed tail. */
    fun cancel() {
        start = null
    }

    fun finish(sample: Sample?, lastScrolledForward: Boolean): Boolean {
        val before = start ?: return false
        start = null
        if (!lastScrolledForward || sample == null || !sample.valid()) return false
        if (sample.tail != before.tail || sample.count != before.count) return false
        val advanced = sample.firstIndex > before.firstIndex ||
            (sample.firstIndex == before.firstIndex && sample.offset > before.offset)
        // For short feeds, wait until the last card actually appears.
        val threshold = if (sample.count <= 2) sample.count else sample.count - 1
        if (!advanced || sample.lastWorkIndex < threshold) return false
        if (!claimed.add(sample.tail)) return false
        if (claimed.size > 64) claimed.remove(claimed.first())
        return true
    }
}
