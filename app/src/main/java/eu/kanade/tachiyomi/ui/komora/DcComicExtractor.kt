package eu.kanade.tachiyomi.ui.komora

import org.jsoup.nodes.Document

internal object DcComicExtractor : ComicExtractor {
    override val source = "dcinside"

    override fun supports(host: String) = host == "dcinside.com" || host.endsWith(".dcinside.com")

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
        )
    }
}
