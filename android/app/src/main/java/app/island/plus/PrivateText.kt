package app.island.plus

/** Prevent accidental credential pastes from becoming a preference, history item or search term. */
internal object PrivateText {
    private val possibleKey = Regex("""(?i)(?:sk-[a-z0-9_-]{12,}|gh[pousr]_[a-z0-9_]{12,}|github_pat_[a-z0-9_]{10,}|bearer\s+[a-z0-9_.-]{10,})""")
    fun suspect(value: String, active: String = "") =
        (active.isNotBlank() && value.contains(active)) || possibleKey.containsMatchIn(value)
    fun safe(value: String) = possibleKey.replace(value, "…")
}
