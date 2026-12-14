package eu.kanade.tachiyomi.ui.komora.atoon

import eu.kanade.tachiyomi.network.NetworkHelper
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.jsoup.Jsoup
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal class AtoonCatalogueProvider(override val baseUrl: String) : AtoonProvider {
    private val origin = baseUrl.toHttpUrl()
    private val client get() = Injekt.get<NetworkHelper>().client

    override suspend fun main(query: AtoonQuery, cursor: String?): AtoonMainPage {
        val url = cursor?.toHttpUrl() ?: origin.resolve("/index-korean.html")!!
        require(url.scheme == origin.scheme && url.host == origin.host && url.port == origin.port)
        val request = Request.Builder().url(url).build()
        return client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "목록 조회 실패: HTTP ${response.code}" }
            parse(checkNotNull(response.body).string(), response.request.url.toString())
        }
    }

    override suspend fun detail(comic: AtoonComic, cursor: String?): AtoonDetailPage =
        error("상세 페이지 연동 준비 중")

    override suspend fun image(url: String, referer: String): ByteArray =
        error("이미지 캐시 연동 준비 중")

    internal fun parse(html: String, pageUrl: String): AtoonMainPage {
        val doc = Jsoup.parse(html, pageUrl)
        val page = pageUrl.toHttpUrl()
        val gallery = checkNotNull(doc.selectFirst(".gallery-content")) { "작품 목록 HTML을 찾을 수 없습니다." }
        val comics = gallery.children().mapNotNull { card ->
            val title = card.selectFirst("h1 a[href]") ?: return@mapNotNull null
            val detail = title.absUrl("href").toHttpUrlOrNull() ?: return@mapNotNull null
            if (detail.host != page.host || detail.scheme != page.scheme || detail.port != page.port) return@mapNotNull null
            val id = Regex("-([0-9]+)[.]html$").find(detail.encodedPath)?.groupValues?.get(1) ?: return@mapNotNull null
            fun field(label: String): String = card.select(".dj-desc tr").firstOrNull {
                it.selectFirst("td")?.text().equals(label, ignoreCase = true)
            }?.select("td")?.getOrNull(1)?.text().orEmpty()
            val cover = card.selectFirst(".dj-img1 img")
            val coverUrl = cover?.let { it.absUrl("data-src").ifBlank { it.absUrl("src") } }
                ?.toHttpUrlOrNull()?.takeIf { it.isHttps }?.toString()
            AtoonComic(
                toonId = "${origin.scheme}://${origin.host}:${origin.port}/$id",
                detailUrl = detail.toString(),
                title = title.text(),
                coverUrl = coverUrl,
                authors = card.select(".artist-list a").eachText(),
                tags = card.select(".relatedtags a").filter { it.text() != "..." }.map { it.text() },
                language = field("Language"),
                category = field("Type"),
                date = card.selectFirst(".date")?.attr("data-posted")?.substringBefore(" ").orEmpty(),
            )
        }.distinctBy { it.toonId }
        val current = page.queryParameter("page")?.toIntOrNull() ?: 1
        val next = doc.select(".page-container a[href]").firstOrNull { it.text().trim().toIntOrNull() == current + 1 }
            ?.absUrl("href")?.toHttpUrlOrNull()
            ?.takeIf { it.host == page.host && it.scheme == page.scheme && it.port == page.port }
            ?.toString()
        return AtoonMainPage(comics, next)
    }
}
