package eu.kanade.tachiyomi.ui.komora.atoon

import android.app.Application
import android.view.View
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONTokener
import org.jsoup.Jsoup
import kotlin.coroutines.resume
import eu.kanade.tachiyomi.network.GET
import okhttp3.Request
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import eu.kanade.tachiyomi.source.online.HttpSource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal object AtoonSource : HttpSource() {
    const val ID = 0x4B4F4D4F52414154L
    override val id = ID
    override val name = "Atoon"
    override val lang = "all"
    override val baseUrl: String get() = AtoonRepository.provider?.baseUrl.orEmpty()
    override val supportsLatest = false
    override val disableRelatedMangas = true
    private fun repository() = AtoonRepository.get(Injekt.get<Application>())

    override suspend fun getPopularManga(page: Int): MangasPage = MangasPage(emptyList(), false)
    override suspend fun getLatestUpdates(page: Int): MangasPage = MangasPage(emptyList(), false)
    override suspend fun getSearchManga(page: Int, query: String, filters: FilterList): MangasPage = MangasPage(emptyList(), false)

    override suspend fun getMangaUpdate(manga: SManga, chapters: List<SChapter>, fetchDetails: Boolean, fetchChapters: Boolean): SMangaUpdate {
        val comic = checkNotNull(repository().comic(manga.url)) { "Atoon 작품 정보 없음" }
        val updated = if (fetchDetails) comic.toManga() else manga
        val list = if (fetchChapters) listOf(SChapter.create().apply {
            url = comic.toonId
            name = comic.title
            chapter_number = 1f
        }) else chapters
        return SMangaUpdate(updated, list)
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        val comic = checkNotNull(repository().comic(chapter.url)) { "Atoon 작품 정보 없음" }
        return AtoonReaderPages.pages(comic)
    }

    override suspend fun getImageUrl(page: Page): String = AtoonReaderPages.imageUrl(page)

    override fun imageRequest(page: Page): Request =
        GET(
            checkNotNull(page.imageUrl),
            headers.newBuilder()
                .set("Referer", checkNotNull(page.url.toHttpUrlOrNull()).newBuilder().fragment(null).build().toString())
                .build(),
        )

    override fun getMangaUrl(manga: SManga): String = baseUrl
    override fun getChapterUrl(chapter: SChapter): String = baseUrl
}

internal fun AtoonComic.toManga(): SManga = SManga.create().also {
    it.url = toonId
    it.title = title
    it.author = authors.joinToString(", ")
    it.genre = tags.joinToString(", ")
    it.thumbnail_url = coverUrl
    it.description = listOf(language, category, date).filter(String::isNotBlank).joinToString(" · ")
    it.status = SManga.COMPLETED
    it.initialized = true
}


// A Reader fragment identifies a browser page, not a different HTTP resource.
// Keep the native chapter identity unchanged and resolve each image on demand.
internal object AtoonReaderPages {
    private val readerPath = Regex("/reader/([0-9]+)[.]html")
    private val renderLock = Mutex()

    private fun sameOrigin(a: HttpUrl, b: HttpUrl): Boolean =
        a.scheme == b.scheme && a.host == b.host && a.port == b.port

    suspend fun pages(comic: AtoonComic): List<Page> {
        val result = AtoonWebCatalogue.load(comic.detailUrl, detail = true)
        val origin = checkNotNull(result.url.toHttpUrlOrNull())
        val expectedId = comic.toonId.substringAfterLast('/')
        val links = Jsoup.parse(result.html, result.url)
            .select(".gallery-preview .thumbnail-list a[href]")
            .mapNotNull { anchor ->
                val link = anchor.absUrl("href").toHttpUrlOrNull() ?: return@mapNotNull null
                val id = readerPath.matchEntire(link.encodedPath)?.groupValues?.get(1)
                val number = link.fragment?.toIntOrNull() ?: return@mapNotNull null
                if (!link.isHttps || !sameOrigin(link, origin) || id != expectedId || number !in 1..5000) {
                    return@mapNotNull null
                }
                number to link
            }
            .distinctBy { it.first }
            .sortedBy { it.first }
        check(links.isNotEmpty()) { "Reader 페이지 링크를 찾을 수 없습니다." }
        check(links.map { it.first } == (1..links.size).toList()) {
            "Reader 페이지 목록이 연속되지 않습니다."
        }
        AtoonDiagnostics.add("Reader page links: ${links.size}; work: $expectedId")
        return links.map { (number, link) -> Page(number - 1, link.toString()) }
    }

    suspend fun imageUrl(page: Page): String = renderLock.withLock {
        withContext(Dispatchers.Main) {
            val expected = checkNotNull(page.url.toHttpUrlOrNull())
            require(expected.isHttps && readerPath.matches(expected.encodedPath))
            require(expected.fragment?.toIntOrNull() == page.index + 1)
            val webView = WebView(Injekt.get<Application>())
            try {
                webView.settings.javaScriptEnabled = true
                webView.settings.domStorageEnabled = true
                webView.settings.allowFileAccess = false
                webView.settings.allowContentAccess = false
                webView.settings.javaScriptCanOpenWindowsAutomatically = false
                val width = View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY)
                val height = View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY)
                webView.measure(width, height)
                webView.layout(0, 0, 1080, 1920)
                var failure: String? = null
                webView.webViewClient = object : WebViewClient() {
                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                        if (request.isForMainFrame) failure = error.description.toString()
                    }

                    override fun onReceivedHttpError(
                        view: WebView,
                        request: WebResourceRequest,
                        errorResponse: android.webkit.WebResourceResponse,
                    ) {
                        if (request.isForMainFrame) failure = "HTTP ${errorResponse.statusCode}"
                    }
                }
                webView.loadUrl(expected.toString())
                var previous: String? = null
                var stable = 0
                val image = withTimeoutOrNull(20000L) {
                    while (true) {
                        delay(500)
                        check(failure == null) { "Reader 조회 실패: $failure" }
                        val current = webView.url?.toHttpUrlOrNull() ?: continue
                        if (!sameOrigin(current, expected) || current.encodedPath != expected.encodedPath ||
                            current.fragment != expected.fragment
                        ) continue
                        val raw = evaluate(webView, """
                            (() => {
                                const selector = '#reader img, #reader-image, #comic-image, #image-container img, .reader-image img, img.reader-image, .reader-content img, #page-image, #comic img';
                                const candidates = Array.from(document.querySelectorAll(selector)).filter(img => {
                                    if (img.tagName !== 'IMG' || !img.complete || img.naturalWidth < 250 || img.naturalHeight < 250) return false;
                                    const r = img.getBoundingClientRect();
                                    const style = getComputedStyle(img);
                                    return style.visibility !== 'hidden' && style.display !== 'none' &&
                                        r.width > 0 && r.height > 0 && r.bottom > 0 && r.right > 0 &&
                                        r.top < innerHeight && r.left < innerWidth;
                                });
                                const urls = [...new Set(candidates.map(img => img.currentSrc || img.src))];
                                return urls.length === 1 ? urls[0] : null;
                            })()
                        """.trimIndent())
                        val candidate = (JSONTokener(raw).nextValue() as? String)
                            ?.toHttpUrlOrNull()?.takeIf { it.isHttps }?.toString()
                        if (candidate != null && candidate == previous) stable++ else stable = 0
                        previous = candidate
                        if (candidate != null && stable >= 2) return@withTimeoutOrNull candidate
                    }
                    @Suppress("UNREACHABLE_CODE")
                    error("Reader image unavailable")
                }
                checkNotNull(image) {
                    AtoonDiagnostics.add("Reader image unresolved: page ${page.index + 1}; selector verification needed")
                    "Reader ${page.index + 1}페이지 이미지를 확인할 수 없습니다."
                }.also {
                    AtoonDiagnostics.add("Reader image resolved: page ${page.index + 1}")
                }
            } finally {
                webView.stopLoading()
                webView.destroy()
            }
        }
    }

    private suspend fun evaluate(webView: WebView, script: String): String =
        suspendCancellableCoroutine { continuation ->
            webView.evaluateJavascript(script) { value ->
                if (continuation.isActive) continuation.resume(value ?: "null")
            }
        }
}
