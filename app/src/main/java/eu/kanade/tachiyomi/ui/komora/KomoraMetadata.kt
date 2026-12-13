package eu.kanade.tachiyomi.ui.komora

internal object KomoraMetadata {
    private fun escape(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun field(name: String, value: String?): String =
        value?.takeIf { it.isNotBlank() }?.let { "<$name>${escape(it)}</$name>" }.orEmpty()

    fun workXml(title: String, author: String?, description: String?, url: String): String =
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?><ComicInfo>" +
            field("Series", title) + field("Summary", description) + field("Writer", author) +
            field("Web", url) + "</ComicInfo>"

    fun chapterXml(title: String, chapter: String, url: String): String =
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?><ComicInfo>" +
            field("Title", chapter) + field("Series", title) +
            field("Number", Regex("""^\d+""").find(chapter)?.value) + field("Web", url) + "</ComicInfo>"
}
