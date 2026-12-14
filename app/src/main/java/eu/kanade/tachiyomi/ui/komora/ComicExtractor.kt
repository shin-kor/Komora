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
    val seriesGroups: List<ComicSeries> = emptyList(),
    val isIndex: Boolean = false,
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
    private val extractors: List<ComicExtractor> = listOf(DCtoonComicExtractor)

    val supportedSites: List<String> get() = extractors.map { it.displayName }

    fun resolve(host: String): ComicExtractor? = extractors.firstOrNull { it.supports(host.lowercase()) }

    fun requireExtractor(url: String, expected: ComicExtractor? = null): ComicExtractor {
        val uri = URI(url.trim())
        require(uri.scheme in listOf("http", "https") && uri.userInfo == null) { "올바른 HTTP(S) 주소가 아닙니다." }
        val extractor = resolve(uri.host.orEmpty())
        require(extractor != null && (expected == null || extractor == expected)) {
            "지원 사이트: " + (expected?.displayName ?: supportedSites.joinToString())
        }
        return extractor
    }

    fun canonicalUrl(url: String): String {
        val uri = URI(url.trim())
        require(uri.scheme in listOf("http", "https") && uri.userInfo == null) { "올바른 HTTP(S) 주소가 아닙니다." }
        return requireExtractor(url).canonicalUrl(uri.toString())
    }

    // Stored origins are metadata, not permission to import from an unsupported site.
    fun storedOriginIdentity(url: String): String {
        val uri = URI(url.trim())
        require(uri.scheme in listOf("http", "https") && uri.host != null && uri.userInfo == null)
        return resolve(uri.host.orEmpty())?.canonicalUrl(uri.toString()) ?: uri.normalize().toString()
    }

    fun extract(extractor: ComicExtractor, sourceUrl: String, document: Document): ExtractedComic {
        require(extractor.supports(URI(document.location()).host.orEmpty().lowercase())) {
            "지원하지 않는 이동 주소입니다."
        }
        return extractor.extract(sourceUrl, document)
    }
}

internal data class ComicChapter(val url: String, val title: String, val name: String)

internal fun cleanPostTitle(title: String): String = title.replace(Regex("""\s+-\s+[^\r\n]+\s*갤러리\s*$"""), "").trim()

internal data class ComicSeries(val id: String, val title: String, val chapters: List<ComicChapter>)

private fun stripComment(title: String) = cleanPostTitle(title).replace(Regex("""\s*(?:\([^()]*\)|\[[^\[\]]*\])\s*$"""), "").trim()

internal fun chapterName(title: String): String? =
    Regex("""(?:^|[^\d])(\d+(?:\s*[~,，–-]\s*\d+)*)(?:\s*(?:화|편|회))?\s*$""")
        .find(stripComment(title))?.groupValues?.get(1)?.replace(Regex("""\s+"""), "")?.replace(Regex("""[,，–-]"""), "~")

internal fun seriesTitle(title: String): String =
    chapterName(title)?.let {
        stripComment(title).replace(Regex("""\s*\d+(?:\s*[~,，–-]\s*\d+)*(?:\s*(?:화|편|회))?\s*$"""), "").trim()
    }?.ifBlank { title } ?: cleanPostTitle(title)

internal fun seriesWorkTitle(title: String): String = seriesTitle(
    title.removePrefix("[시리즈]").trim().replace(Regex("""\s+\d+\s*[~–-]\s*$"""), ""),
).replace(Regex("""\s*(?:링크\s*정리|회차\s*정리|목차|링크\s*모음)\s*$"""), "").trim()

internal fun sortedComicChapters(chapters: List<ComicChapter>): List<ComicChapter> =
    chapters.distinctBy { ComicExtractors.canonicalUrl(it.url) }
        .sortedBy { Regex("""^\d+""").find(it.name)?.value?.toIntOrNull() ?: Int.MAX_VALUE }

internal fun chapterWarnings(chapters: List<ComicChapter>): List<String> {
    val counts = sortedMapOf<Int, Int>()
    chapters.forEach { chapter ->
        val nums = chapterName(chapter.name)?.split("~")?.mapNotNull { it.toIntOrNull() }.orEmpty()
        if (nums.isEmpty()) return@forEach
        val start = nums.first()
        val end = nums.last()
        if (start < 0 || end < start || end > 10000 || end - start > 1000) return@forEach
        for (number in start..end) counts[number] = (counts[number] ?: 0) + 1
    }
    if (counts.isEmpty()) return emptyList()
    val missing = (counts.firstKey()..counts.lastKey()).filter { it !in counts }
    val overlap = counts.filterValues { it > 1 }.keys
    return listOfNotNull(
        missing.takeIf { it.isNotEmpty() }?.let { "누락 회차 번호: " + it.take(40).joinToString(", ") },
        overlap.takeIf { it.isNotEmpty() }?.let { "겹치는 회차 번호: " + it.take(40).joinToString(", ") },
    )
}
