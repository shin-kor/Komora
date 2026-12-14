package eu.kanade.tachiyomi.ui.komora.atoon

internal data class AtoonComic(
    val toonId: String,
    val detailUrl: String,
    val title: String,
    val coverUrl: String?,
    val authors: List<String>,
    val tags: List<String>,
    val language: String,
    val category: String,
    val date: String,
)

internal data class AtoonQuery(
    val text: String = "",
    val filters: Map<String, String> = emptyMap(),
)

internal data class AtoonMainPage(
    val comics: List<AtoonComic>,
    val next: String?,
)

internal data class AtoonImage(
    val index: Int,
    val url: String,
)

internal data class AtoonDetailPage(
    val images: List<AtoonImage>,
    val next: String?,
)

// The implementation will own the actual URL, cookies, pagination and HTML selectors.
internal interface AtoonProvider {
    val baseUrl: String
    suspend fun main(query: AtoonQuery, cursor: String?): AtoonMainPage
    suspend fun detail(comic: AtoonComic, cursor: String?): AtoonDetailPage
    suspend fun image(url: String, referer: String): ByteArray
}
