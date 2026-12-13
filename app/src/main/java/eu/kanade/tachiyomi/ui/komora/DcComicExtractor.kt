package eu.kanade.tachiyomi.ui.komora

import org.jsoup.nodes.Document
import java.net.URI

internal object DcComicExtractor : ComicExtractor {
    override val source = "dcinside"
    override val displayName = "DC인사이드"

    override fun supports(host: String) = host == "dcinside.com" || host.endsWith(".dcinside.com")

    override fun canonicalUrl(url: String): String {
        val uri = URI(url)
        val mobile = Regex("""/board/([^/]+)/(\d+)/?$""").matchEntire(uri.path)
        if (mobile != null) return "https://m.dcinside.com/board/${mobile.groupValues[1]}/${mobile.groupValues[2]}"
        val query = uri.rawQuery.orEmpty().split('&').mapNotNull {
            val pair = it.split('=', limit = 2)
            if (pair.size == 2) pair[0] to pair[1] else null
        }.toMap()
        val board = query["id"]
        val number = query["no"]
        if (uri.path.trimEnd('/').endsWith("/board/view") && board != null && number != null &&
            board.matches(Regex("[A-Za-z0-9_-]+")) && number.matches(Regex("[0-9]+"))
        ) {
            return "https://m.dcinside.com/board/$board/$number"
        }
        return super.canonicalUrl(url)
    }

    override fun extract(sourceUrl: String, document: Document): ExtractedComic {
        val images = document.select(".write_div img, .writing_view_box img, .thum-txtin img, .gallview_contents .write_div img")
            .mapNotNull { image ->
                if (image.hasClass("written_dccon")) return@mapNotNull null
                listOf("data-original", "data-src", "src").firstNotNullOfOrNull { attr ->
                    image.absUrl(attr).takeIf { it.startsWith("https://") || it.startsWith("http://") }
                }
            }.distinct()
        val title = document.selectFirst(".title_subject, .tit_subject")?.text()
            ?.takeIf { it.isNotBlank() } ?: document.title()
        return ExtractedComic(
            source = source,
            sourceUrl = sourceUrl,
            resolvedUrl = document.location(),
            title = title,
            images = images,
            cover = images.firstOrNull(),
            chapters = seriesChapters(document),
        )
    }
    fun seriesChapters(document: Document): List<ComicChapter> =
        document.select(".dc_series a[href], .series_list a[href], .series_wrap a[href]")
            .mapNotNull { link ->
                val url = link.absUrl("href")
                val uri = runCatching { URI(url) }.getOrNull() ?: return@mapNotNull null
                if (uri.scheme !in listOf("http", "https") || !supports(uri.host.orEmpty())) return@mapNotNull null
                val mobile = Regex("""/board/[^/]+/\d+/?$""").matches(uri.path)
                val desktop = uri.path.endsWith("/board/view/") && uri.query.orEmpty().contains("no=")
                if (!mobile && !desktop) return@mapNotNull null
                val title = link.text().trim().ifBlank { return@mapNotNull null }
                ComicChapter(url, title, chapterName(title) ?: title)
            }.distinctBy { canonicalUrl(it.url) }.take(100)
}
