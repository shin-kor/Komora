package eu.kanade.tachiyomi.ui.komora

import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI

internal object DCtoonComicExtractor : ComicExtractor {
    override val source = "DCtoon"
    override val displayName = "DCtoon"

    override fun supports(host: String) = host == "dcinside.com" || host.endsWith(".dcinside.com")

    override fun canonicalUrl(url: String): String {
        val uri = URI(url)
        val mobile = Regex("""/board/([^/]+)/(\d+)/?$""").matchEntire(uri.path)
        if (mobile != null) return "https://m.dcinside.com/board/${mobile.groupValues[1]}/${mobile.groupValues[2]}"
        // Desktop series links may use the public short permalink /gallery/number.
        if (uri.host.equals("gall.dcinside.com", ignoreCase = true)) {
            val short = Regex("""/([A-Za-z0-9_-]+)/(\d+)/?$""").matchEntire(uri.path)
            if (short != null) return "https://m.dcinside.com/board/" + short.groupValues[1] + "/" + short.groupValues[2]
        }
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

    override fun extract(sourceUrl: String, document: Document): ExtractedComic = extractPage(sourceUrl, document, true)

    fun extractPage(sourceUrl: String, document: Document, discoverSeries: Boolean): ExtractedComic {
        val images = document.select(".write_div img, .writing_view_box img, .thum-txtin img, .gallview_contents .write_div img")
            .mapNotNull { image ->
                if (image.hasClass("written_dccon")) return@mapNotNull null
                listOf("data-original", "data-src", "src").firstNotNullOfOrNull { attr ->
                    image.absUrl(attr).takeIf { acceptsImage(it) }
                }
            }.distinct()
        val title = document.selectFirst(".title_subject, .tit_subject")?.text()
            ?.takeIf { it.isNotBlank() } ?: document.title()
        val groups = if (discoverSeries) seriesGroups(document) else emptyList()
        val linked = groups.flatMap { it.chapters }
        val isIndex = linked.isNotEmpty() && (Regex("링크\\s*(정리|모음)|회차\\s*정리|목차|전체\\s*모음").containsMatchIn(title) || images.isEmpty())
        return ExtractedComic(
            source = source,
            sourceUrl = sourceUrl,
            resolvedUrl = document.location(),
            title = cleanPostTitle(title),
            images = images,
            cover = images.firstOrNull(),
            chapters = sortedComicChapters(linked),
            seriesGroups = groups,
            isIndex = isIndex,
            series = groups.firstOrNull()?.title?.let(::seriesWorkTitle)?.takeIf { it.isNotBlank() },
        )
    }
    private fun chapterLink(link: Element): ComicChapter? {
        val url = link.absUrl("href")
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (uri.scheme !in listOf("http", "https") || uri.userInfo != null || !supports(uri.host.orEmpty().lowercase())) return null
        val canonical = canonicalUrl(url)
        if (!Regex("""https://m\.dcinside\.com/board/[^/]+/\d+""").matches(canonical)) return null
        val title = link.text().trim().removePrefix("·").trim().ifBlank { return null }
        return ComicChapter(canonical, title, chapterName(title) ?: title)
    }

    fun seriesGroups(document: Document): List<ComicSeries> {
        val groups = mutableListOf<ComicSeries>()
        val containers = document.select(".dc_series, .series_list, .series_wrap, .series_box, .series_content, .series_cont")
        // Official series headings can be outside the known CSS containers.
        // Match the explicit heading and bullet-style chapter links in document order.
        val headingPattern = Regex("""^\[\s*시리즈\s*\]\s*""")
        val nodes = document.getAllElements()
        fun headingText(element: Element): String? {
            if (element.tagName() in listOf("script", "style", "body", "html")) return null
            val own = element.ownText().trim()
            val full = element.text().trim()
            val text = if (headingPattern.containsMatchIn(own) && full.length <= 300) full
            else if (full.length <= 300 && headingPattern.containsMatchIn(full) &&
                element.children().none { headingPattern.containsMatchIn(it.text().trim()) } &&
                element.select("a[href]").none { chapterLink(it) != null }) full else return null
            return text.replaceFirst(headingPattern, "").trim().ifBlank { "시리즈" }
        }
        val headings = nodes.mapNotNull { node -> headingText(node)?.let { node to it } }
            .filter { (node, _) -> node.select("a[href]").none { chapterLink(it) != null } }
        if (headings.isNotEmpty()) {
            val headingMap = headings.toMap()
            var heading: String? = null
            var links = mutableListOf<ComicChapter>()
            fun finish() {
                val name = heading ?: return
                if (links.isNotEmpty()) groups += ComicSeries("heading-" + groups.size, name, sortedComicChapters(links))
            }
            val allowed = containers.flatMap { it.select("a[href]") }.toSet()
            nodes.forEach { element ->
                val label = headingMap[element]
                if (label != null) {
                    finish()
                    heading = label
                    links = mutableListOf()
                } else if (element.tagName() == "a" && heading != null) {
                    val bullet = element.text().trimStart().firstOrNull() in listOf('·', 'ㆍ', '•', '∙', '・')
                    if (element in allowed || bullet) chapterLink(element)?.let { links += it }
                }
            }
            finish()
            if (groups.isNotEmpty()) return groups
        }
        val seen = mutableSetOf<String>()
        val candidates = containers.filter { box ->
            box.select("a[href]").any { chapterLink(it) != null } &&
                containers.none { inner -> inner !== box && inner.parents().any { it === box } &&
                    inner.select("a[href]").any { chapterLink(it) != null } &&
                    inner.selectFirst(".series_title, .series_tit, .tit, .title, h3, h4, strong") != null }
        }
        candidates.forEach { box ->
            val links = box.select("a[href]").mapNotNull(::chapterLink).distinctBy { it.url }
            if (links.isEmpty() || !seen.add(links.joinToString("|") { it.url })) return@forEach
            val heading = box.selectFirst(".series_title, .series_tit, .tit, .title, h3, h4, strong")?.text()?.trim()
                ?.takeIf { it.isNotBlank() } ?: box.previousElementSibling()?.takeIf { it.text().startsWith("[시리즈]") }?.text()
                ?: box.ownText().trim().takeIf { it.isNotBlank() } ?: "시리즈 " + (groups.size + 1)
            groups += ComicSeries("series-" + groups.size, heading.removePrefix("[시리즈]").trim(), sortedComicChapters(links))
        }
        if (groups.isNotEmpty()) return groups.filter { group ->
            groups.none { other -> other !== group && other.chapters.size > group.chapters.size && other.chapters.map { it.url }.containsAll(group.chapters.map { it.url }) && other.title == group.title }
        }
        val body = document.select(".write_div a[href], .writing_view_box a[href]").mapNotNull(::chapterLink)
            .filter { chapterName(it.title) != null }.distinctBy { it.url }
        return if (body.size >= 2) listOf(ComicSeries("body", "본문 회차 링크", sortedComicChapters(body))) else emptyList()
    }

    fun seriesChapters(document: Document): List<ComicChapter> = sortedComicChapters(seriesGroups(document).flatMap { it.chapters })
}
