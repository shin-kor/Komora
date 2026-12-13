package eu.kanade.tachiyomi.ui.komora

import org.jsoup.nodes.Document
import java.net.URI

internal object XkcdComicExtractor : ComicExtractor {
    override val source = "xkcd"
    override val displayName = "xkcd"

    override fun supports(host: String): Boolean = host == "xkcd.com" || host == "www.xkcd.com"

    override fun canonicalUrl(url: String): String {
        val uri = URI(url)
        val number = uri.path.trim('/').toLongOrNull()
        return if (number != null && number > 0) "https://xkcd.com/$number/" else super.canonicalUrl(url)
    }

    override fun extract(sourceUrl: String, document: Document): ExtractedComic {
        val canonical = canonicalUrl(document.location())
        val number = URI(canonical).path.trim('/').toLongOrNull()
        require(number != null && number > 0) { "개별 만화 게시글 주소를 입력하세요." }
        val image = document.selectFirst("#comic img") ?: error("만화 이미지를 찾지 못했습니다.")
        val url = image.absUrl("src")
        require(acceptsImage(url) && URI(url).host == "imgs.xkcd.com") { "지원하지 않는 이미지 주소입니다." }
        val title = document.selectFirst("#ctitle")?.text()?.takeIf { it.isNotBlank() }
            ?: error("만화 제목을 찾지 못했습니다.")
        return ExtractedComic(
            source = source,
            sourceUrl = canonical,
            resolvedUrl = document.location(),
            title = title,
            images = listOf(url),
            author = "Randall Munroe",
            chapter = number.toString(),
            cover = url,
            description = image.attr("title").ifBlank { null },
        )
    }
}
