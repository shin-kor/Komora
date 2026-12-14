package eu.kanade.tachiyomi.ui.komora.atoon

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.net.URLEncoder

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
    val kind: String? = null,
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


internal object AtoonSearch {
    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    fun url(base: String, kind: String?, value: String?): HttpUrl {
        val origin = base.toHttpUrl()
        val term = value.orEmpty().trim()
        return when (kind) {
            "artist" -> {
                require(term.isNotEmpty())
                origin.newBuilder().encodedPath("/artist/${encode(term)}-korean.html").query(null).fragment(null).build()
            }
            "tag" -> {
                require(term.isNotEmpty())
                val excluded = term.startsWith("-")
                val raw = term.removePrefix("-").trim()
                val prefix = when {
                    raw.endsWith("♂") -> "male"
                    raw.endsWith("♀") -> "female"
                    else -> "tag"
                }
                val tag = raw.removeSuffix("♂").removeSuffix("♀").trim()
                require(tag.isNotEmpty())
                if (excluded) {
                    val query = "-$prefix:$tag language:korean"
                    checkNotNull(origin.resolve("/search.html?${encode(query)}"))
                } else {
                    val segment = if (prefix == "tag") encode(tag) else "$prefix:${encode(tag)}"
                    origin.newBuilder().encodedPath("/tag/$segment-korean.html").query(null).fragment(null).build()
                }
            }
            else -> checkNotNull(origin.resolve("/index-korean.html"))
        }
    }
}
