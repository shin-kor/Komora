package eu.kanade.tachiyomi.ui.komora.atoon

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.TimeoutCancellationException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

internal data class AtoonWorkDetail(
    val comic: AtoonComic,
    val series: String,
    val group: String,
    val characters: List<String>,
    val previews: List<AtoonImage>,
)

// Accept explicitly labelled totals only; preview thumbnails may be a partial sample.
internal fun parseAtoonPageCount(root: Element): Int? {
    val labels = setOf("pages", "page count", "total pages", "length", "페이지", "총 페이지")
    fun count(raw: String): Int? = Regex("""^\s*(?:총\s*)?(\d{1,4})\s*(?:pages?|페이지|장)?\s*$""", RegexOption.IGNORE_CASE)
        .matchEntire(raw)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1..5000 }
    for (element in root.select("[data-page-count], [data-total-pages]")) {
        for (attr in listOf("data-page-count", "data-total-pages")) {
            count(element.attr(attr))?.let { return it }
        }
    }
    for (row in root.select("tr")) {
        val cells = row.select("td, th")
        if (cells.size >= 2 && cells[0].text().trim().trimEnd(':').lowercase() in labels) {
            count(cells[1].text())?.let { return it }
        }
    }
    for (element in root.select("#page-count, #page_count, #total-pages, #pages, .page-count, .total-pages")) {
        count(element.text())?.let { return it }
    }
    return null
}

internal object AtoonDetailLoader {
    suspend fun load(comic: AtoonComic): AtoonWorkDetail = withContext(Dispatchers.IO) {
        AtoonDiagnostics.add("Detail load: ${comic.detailUrl}")
        val result = try {
            AtoonWebCatalogue.load(comic.detailUrl, detail = true)
        } catch (e: TimeoutCancellationException) {
            AtoonDiagnostics.add("Detail timeout (30s)")
            error("상세 화면 조회 시간 초과")
        }
        parse(comic, result.html, result.url)
    }

    internal fun parse(comic: AtoonComic, html: String, url: String): AtoonWorkDetail {
        val doc = Jsoup.parse(html, url)
        val title = checkNotNull(doc.selectFirst("#gallery-brand")) { "작품 제목을 찾을 수 없습니다." }
        fun text(selector: String): String = doc.selectFirst(selector)?.text().orEmpty()
        fun imageUrl(image: Element?): String? = image?.let { img ->
            sequenceOf("data-komora-current-src", "data-src", "src")
                .mapNotNull { img.absUrl(it).toHttpUrlOrNull()?.takeIf { value -> value.isHttps } }
                .firstOrNull()?.toString()
        }
        val origin = checkNotNull(url.toHttpUrlOrNull())
        val previews = doc.select(".gallery-preview .thumbnail-list li").mapNotNull { item ->
            val link = item.selectFirst("a[href]")?.absUrl("href")?.toHttpUrlOrNull() ?: return@mapNotNull null
            if (link.host != origin.host || link.scheme != origin.scheme || link.port != origin.port) return@mapNotNull null
            val index = link.fragment?.toIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
            val image = imageUrl(item.selectFirst("img")) ?: return@mapNotNull null
            AtoonImage(index - 1, image)
        }.distinctBy { it.index }.sortedBy { it.index }
        val updated = comic.copy(
            title = title.text().ifBlank { comic.title },
            coverUrl = imageUrl(doc.selectFirst("#bigtn_img")) ?: comic.coverUrl,
            authors = doc.select("#artists a").eachText().ifEmpty { comic.authors },
            tags = doc.select("#tags a").eachText(),
            category = text("#type").ifBlank { comic.category },
            language = text("#language").ifBlank { comic.language },
            date = text(".gallery-info .date").ifBlank { comic.date },
            pageCount = parseAtoonPageCount(doc) ?: comic.pageCount,
        )
        AtoonDiagnostics.add("Detail parsed: ${updated.title}; tags: ${updated.tags.size}; preview thumbnails: ${previews.size}; related ignored")
        return AtoonWorkDetail(updated, text("#series"), text("#groups"), doc.select("#characters a").eachText(), previews)
    }
}
