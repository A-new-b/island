package app.island.plus

/** Platform search is a manual fallback. Never copy the URL's query string or a guessed title. */
internal data class SearchHint(val label: String, val text: String, val where: String) {
    val copyAction: String get() = if (where == "B 站") "复制 $label" else "复制$label"

    companion object {
        fun from(url: String): SearchHint? {
            val id = Sources.identity(url) ?: return null
            return when {
                id.startsWith("bili:BV") -> SearchHint("BV 号", id.split(':')[1], "B 站")
                id.startsWith("bili:av") -> SearchHint("AV 号", id.split(':')[1], "B 站")
                id.startsWith("gh:") -> {
                    val slug = id.removePrefix("gh:").split('/').take(2).joinToString("/")
                    SearchHint("仓库名", slug, "GitHub")
                }
                else -> null
            }
        }
    }
}
