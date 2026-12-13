package eu.kanade.tachiyomi.ui.komora

import org.jsoup.nodes.Document
import java.net.URI

internal data class ExtractedComic(
    val source: String,
    val sourceUrl: String,
    val resolvedUrl: String,
    val title: String,
    val images: List<String>,
    val author: String? = null,
    val series: String? = null,
    val chapter: String? = null,
    val cover: String? = null,
    val description: String? = null,
    val publishedDate: String? = null,
    val chapters: List<ComicChapter> = emptyList(),
)

internal interface ComicExtractor {
    val source: String

    val displayName: String get() = source

    fun supports(host: String): Boolean

    fun canonicalUrl(url: String): String = URI(url).normalize().toString()

    fun acceptsImage(url: String): Boolean = runCatching {
        val uri = URI(url)
        uri.scheme in listOf("http", "https") && uri.host != null && uri.userInfo == null
    }.getOrDefault(false)

    fun extract(sourceUrl: String, document: Document): ExtractedComic
}

internal object ComicExtractors {
    private val extractors: List<ComicExtractor> = listOf(DcComicExtractor, XkcdComicExtractor)

    val supportedSites: List<String> get() = extractors.map { it.displayName }

    fun resolve(host: String): ComicExtractor? = extractors.firstOrNull { it.supports(host.lowercase()) }

    fun canonicalUrl(url: String): String {
        val uri = URI(url.trim())
        require(uri.scheme in listOf("http", "https") && uri.userInfo == null) { "올바른 HTTP(S) 주소가 아닙니다." }
        return requireNotNull(resolve(uri.host.orEmpty())) { "지원하지 않는 사이트입니다." }.canonicalUrl(uri.toString())
    }

    fun extract(extractor: ComicExtractor, sourceUrl: String, document: Document): ExtractedComic {
        require(extractor.supports(URI(document.location()).host.orEmpty().lowercase())) {
            "지원하지 않는 이동 주소입니다."
        }
        return extractor.extract(sourceUrl, document)
    }
}

internal data class ComicChapter(val url: String, val title: String, val name: String)

internal fun chapterName(title: String): String? =
    Regex("""(?:^|\s)(\d+(?:\s*[~–-]\s*\d+)?)(?:\s*(?:화|편|회))?\s*$""")
        .find(title)?.groupValues?.get(1)?.replace(" ", "")

internal fun seriesTitle(title: String): String =
    chapterName(title)?.let {
        title.replace(Regex("""\s*\d+(?:\s*[~–-]\s*\d+)?(?:\s*(?:화|편|회))?\s*$"""), "").trim()
    }?.ifBlank { title } ?: title
