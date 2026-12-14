package eu.kanade.tachiyomi.ui.komora.atoon

import android.graphics.BitmapFactory
import eu.kanade.tachiyomi.network.NetworkHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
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
        val url = cursor?.toHttpUrl() ?: AtoonSearch.url(baseUrl, query.kind, query.text)
        require(url.scheme == origin.scheme && url.host == origin.host && url.port == origin.port)
        AtoonDiagnostics.add("GET $url (OkHttp)")
        val request = Request.Builder().url(url).build()
        val direct = try {
            client.newCall(request).execute().use { response ->
            AtoonDiagnostics.add("HTTP ${response.code}; final URL: ${response.request.url}; protocol: ${response.protocol}; content-type: ${response.header("Content-Type")}")
            AtoonDiagnostics.add("User-Agent: ${response.request.header("User-Agent") ?: "(none)"}")
            check(response.isSuccessful) { "목록 조회 실패: HTTP ${response.code}" }
            val html = checkNotNull(response.body).string()
            AtoonDiagnostics.add("HTML chars: ${html.length}")
            parse(html, response.request.url.toString())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AtoonDiagnostics.add("OkHttp failed: ${e.javaClass.simpleName}: ${e.message}")
            null
        }
        if (direct != null && (direct.comics.isNotEmpty() || query.kind != null)) {
            AtoonDiagnostics.add("Catalogue source: OkHttp")
            return direct
        }
        AtoonDiagnostics.add("OkHttp catalogue empty or unavailable; trying WebView")
        val rendered = try {
            AtoonWebCatalogue.load(url.toString())
        } catch (e: TimeoutCancellationException) {
            AtoonDiagnostics.add("WebView catalogue timeout (30s)")
            error("WebView 작품 목록 생성 시간 초과 (30초)")
        }
        val result = parse(rendered.html, rendered.url)
        AtoonDiagnostics.add("Catalogue source: WebView; works: ${result.comics.size}")
        check(result.comics.isNotEmpty()) { "WebView에서도 작품을 추출하지 못했습니다." }
        return result
    }

    override suspend fun detail(comic: AtoonComic, cursor: String?): AtoonDetailPage =
        error("상세 페이지 연동 준비 중")

    override suspend fun image(url: String, referer: String): ByteArray {
        val target = checkNotNull(url.toHttpUrlOrNull()) { "Invalid image URL" }
        require(target.isHttps) { "HTTPS image URL required" }
        val sourcePage = referer.toHttpUrlOrNull()
        val referrer = sourcePage?.takeIf { it.isHttps && it.host == origin.host && it.port == origin.port }
            ?.let { "${it.scheme}://${it.host}${if (it.port == 443) "" else ":${it.port}"}/" }
        val request = Request.Builder().url(target)
            .header("Accept", "image/avif,image/webp,image/png,image/jpeg,image/*;q=0.8")
            .apply { if (referrer != null) header("Referer", referrer) }
            .build()
        AtoonDiagnostics.add("Image GET: $target (OkHttp); Referer: $referrer")
        return client.newCall(request).execute().use { response ->
            AtoonDiagnostics.add("Image HTTP ${response.code}; final URL: ${response.request.url}; content-type: ${response.header("Content-Type")}")
            AtoonDiagnostics.add("Image request Accept: ${response.request.header("Accept")}; Referer: ${response.request.header("Referer")}; User-Agent: ${response.request.header("User-Agent")}; protocol: ${response.protocol}")
            if (!response.isSuccessful) {
                AtoonDiagnostics.add("Image error response: ${response.code} ${response.message}; content-length: ${response.header("Content-Length")}; server: ${response.header("Server")}")
            }
            check(response.isSuccessful) { "Image HTTP ${response.code}" }
            val body = checkNotNull(response.body)
            val maxBytes = 16L * 1024 * 1024
            check(body.contentLength() <= maxBytes) { "Image exceeds 16 MiB" }
            val source = body.source()
            check(!source.request(maxBytes + 1)) { "Image exceeds 16 MiB" }
            val bytes = source.readByteArray()
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            AtoonDiagnostics.add("Image bytes: ${bytes.size}; dimensions: ${options.outWidth}x${options.outHeight}; format: ${options.outMimeType}")
            check(options.outWidth > 0 && options.outHeight > 0) { "Image format or data invalid" }
            bytes
        }
    }

    internal fun parse(html: String, pageUrl: String): AtoonMainPage {
        val doc = Jsoup.parse(html, pageUrl)
        val page = pageUrl.toHttpUrl()
        AtoonDiagnostics.add("Document title: ${doc.title()}; gallery-content: ${doc.select(".gallery-content").size}; h1 links: ${doc.select("h1 a[href]").size}")
        val gallery = checkNotNull(doc.selectFirst(".gallery-content")) { "작품 목록 HTML을 찾을 수 없습니다." }
        val excluded = mutableMapOf<String, Int>()
        fun skip(reason: String): AtoonComic? {
            excluded[reason] = (excluded[reason] ?: 0) + 1
            return null
        }
        AtoonDiagnostics.add("Selector: .gallery-content > *; title: h1 a[href]; ID: numeric suffix before .html; candidates: ${gallery.children().size}")
        val comics = gallery.children().mapNotNull { card ->
            val title = card.selectFirst("h1 a[href]") ?: return@mapNotNull skip("missing title link")
            val detail = title.absUrl("href").toHttpUrlOrNull() ?: return@mapNotNull skip("invalid detail URL")
            if (detail.host != page.host || detail.scheme != page.scheme || detail.port != page.port) return@mapNotNull skip("different origin")
            val id = Regex("-([0-9]+)[.]html$").find(detail.encodedPath)?.groupValues?.get(1) ?: return@mapNotNull skip("ID suffix mismatch")
            fun field(label: String): String = card.select(".dj-desc tr").firstOrNull {
                it.selectFirst("td")?.text().equals(label, ignoreCase = true)
            }?.select("td")?.getOrNull(1)?.text().orEmpty()
            val cover = card.selectFirst(".dj-img1 img")
            val coverUrl = cover?.let { image ->
                sequenceOf("data-komora-current-src", "data-src", "src")
                    .mapNotNull { image.absUrl(it).toHttpUrlOrNull()?.takeIf { url -> url.isHttps } }
                    .firstOrNull()?.toString()
            }
            if (cover != null && cover.hasAttr("data-komora-current-src")) {
                AtoonDiagnostics.add("Cover selected by browser: ${cover.absUrl("data-komora-current-src")}; data-src: ${cover.absUrl("data-src")}")
            }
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
        AtoonDiagnostics.add("Parsed unique works: ${comics.size}; excluded: $excluded; covers: ${comics.count { it.coverUrl != null }}; next: $next")
        comics.take(5).forEach { AtoonDiagnostics.add("Work: ${it.title}; detail: ${it.detailUrl}; cover: ${it.coverUrl}") }
        return AtoonMainPage(comics, next)
    }
}
