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
        )
        AtoonDiagnostics.add("Detail parsed: ${updated.title}; tags: ${updated.tags.size}; preview thumbnails: ${previews.size}; related ignored")
        return AtoonWorkDetail(updated, text("#series"), text("#groups"), doc.select("#characters a").eachText(), previews)
    }
}
