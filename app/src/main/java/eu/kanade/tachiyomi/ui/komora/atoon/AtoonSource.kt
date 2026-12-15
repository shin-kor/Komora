package eu.kanade.tachiyomi.ui.komora.atoon

import android.app.Application
import android.os.SystemClock
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONTokener
import kotlin.coroutines.resume
import eu.kanade.tachiyomi.network.GET
import okhttp3.Request
import okhttp3.Response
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
    override val baseUrl: String get() = AtoonSettings.baseUrl(Injekt.get<Application>())
    override val supportsLatest = false
    override val disableRelatedMangas = true
    private fun repository() = AtoonRepository.get(Injekt.get<Application>())

    override suspend fun getPopularManga(page: Int): MangasPage = MangasPage(emptyList(), false)
    override suspend fun getLatestUpdates(page: Int): MangasPage = MangasPage(emptyList(), false)
    override suspend fun getSearchManga(page: Int, query: String, filters: FilterList): MangasPage = MangasPage(emptyList(), false)

    override suspend fun getMangaUpdate(manga: SManga, chapters: List<SChapter>, fetchDetails: Boolean, fetchChapters: Boolean): SMangaUpdate {
        val registered = Injekt.get<tachiyomi.domain.manga.repository.MangaRepository>().getMangaByUrlAndSourceId(manga.url, ID)
        // A favorite work owns its chapter list; network metadata must not replace it.
        if (registered?.favorite == true && chapters.isNotEmpty()) {
            val original = repository().comic(manga.url)
            if (fetchChapters && original != null && chapters.size == 1 && chapters.single().url == original.toonId) {
                chapters.single().name = original.chapterName
            }
            return SMangaUpdate(manga, chapters)
        }
        val comic = checkNotNull(repository().comic(manga.url)) { "Atoon 작품 정보 없음" }
        val updated = if (fetchDetails && registered?.favorite != true) comic.toManga() else manga
        val list = if (fetchChapters && chapters.isEmpty()) listOf(SChapter.create().apply {
            url = comic.toonId
            name = comic.chapterName
            chapter_number = 1f
        }) else chapters.also { existing ->
            if (fetchChapters && existing.size == 1 && existing.single().url == comic.toonId) {
                existing.single().name = comic.chapterName
            }
        }
        return SMangaUpdate(updated, list)
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        AtoonDiagnostics.add("Reader getPageList: ${chapter.url}")
        return try {
            val comic = repository().comic(chapter.url)
            if (comic != null) AtoonReaderPages.pages(comic) else AtoonReaderPages.pagesFromId(chapter.url)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AtoonDiagnostics.add("Reader page list failure: ${e.javaClass.simpleName}: ${e.message}")
            throw e
        }
    }

    override suspend fun getImageUrl(page: Page): String = try {
        AtoonReaderPages.imageUrl(page)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AtoonDiagnostics.add("Reader image URL failure: page ${page.number}; ${e.javaClass.simpleName}: ${e.message}")
        throw e
    }

    override suspend fun getImage(page: Page): Response {
        return try {
            AtoonReaderPages.imageRequests.withPermit {
                if (page.imageUrl.isNullOrEmpty()) page.imageUrl = AtoonReaderPages.imageUrl(page)
                val originalCacheKey = page.imageUrl
                try {
                    super.getImage(page)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (!e.message.orEmpty().contains(Regex("(?<![0-9])(401|403|404|410)(?![0-9])"))) throw e
                    AtoonReaderPages.invalidateImage(page)
                    page.imageUrl = AtoonReaderPages.imageUrl(page, force = true)
                    val recovered = super.getImage(page)
                    // HttpPageLoader captures this key before calling getImage. Keep its stream/cache identity consistent.
                    page.imageUrl = originalCacheKey
                    recovered
                }
            }.also { response ->
                AtoonDiagnostics.add("Reader image HTTP ${response.code}: page ${page.number}; type=${response.header("Content-Type")}")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AtoonReaderPages.invalidateImage(page)
            page.imageUrl = null
            AtoonDiagnostics.add("Reader image request failure: page ${page.number}; ${e.javaClass.simpleName}: ${e.message}")
            throw e
        }
    }

    override fun imageRequest(page: Page): Request =
        GET(
            checkNotNull(page.imageUrl),
            headers.newBuilder()
                .set("Referer", checkNotNull(page.url.toHttpUrlOrNull()).newBuilder().fragment(null).build().toString())
                .build(),
        )

    override fun getMangaUrl(manga: SManga): String = AtoonReaderPages.readerUrl(manga.url).toString()
    override fun getChapterUrl(chapter: SChapter): String = AtoonReaderPages.readerUrl(chapter.url).toString()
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
// Keep native chapter identity unchanged and resolve each image on demand.
internal object AtoonReaderPages {
    private val readerPath = Regex("/reader/([0-9]+)[.]html")
    private val renderLock = Mutex()
    val imageRequests = Semaphore(2)
    private const val CACHE_TTL = 10 * 60_000L
    private data class Cached<T>(val value: T, val time: Long)
    private val pageCounts = android.util.LruCache<String, Cached<List<Int>>>(32)
    private val imageUrls = android.util.LruCache<String, Cached<String>>(500)
    private val handler = Handler(Looper.getMainLooper())
    private var reusableView: WebView? = null
    private val idleRelease = Runnable { releaseView() }

    private fun releaseView() {
        handler.removeCallbacks(idleRelease)
        val view = reusableView ?: return
        reusableView = null
        try {
            view.stopLoading()
            view.destroy()
        } finally { AtoonPerformance.viewClosed() }
    }

    private fun <T : Any> fresh(cache: android.util.LruCache<String, Cached<T>>, key: String): T? {
        val entry = cache.get(key) ?: return null
        if (SystemClock.elapsedRealtime() - entry.time < CACHE_TTL) return entry.value
        cache.remove(key)
        return null
    }

    private fun sameOrigin(a: HttpUrl, b: HttpUrl): Boolean =
        a.scheme == b.scheme && a.host == b.host && a.port == b.port

    fun readerUrl(comicId: String): HttpUrl {
        val identity = checkNotNull(comicId.toHttpUrlOrNull()) { "Invalid Atoon work ID" }
        val id = identity.pathSegments.singleOrNull()
        require(identity.isHttps && id != null && id.matches(Regex("[0-9]+")))
        return checkNotNull(identity.resolve("/reader/$id.html#1"))
    }

    suspend fun pages(comic: AtoonComic): List<Page> {
        val reader = readerUrl(comic.toonId)
        val detail = checkNotNull(comic.detailUrl.toHttpUrlOrNull())
        require(sameOrigin(reader, detail))
        return pagesFromId(comic.toonId)
    }

    private suspend fun pageNumbers(comicId: String, metadataOnly: Boolean = false): List<Int> {
        val reader = readerUrl(comicId)
        val numbers = fresh(pageCounts, comicId) ?: render(reader, "page list", metadataOnly = metadataOnly) { webView ->
            val raw = evaluate(webView, """
                (() => {
                    const values = Array.from(document.querySelectorAll('#single-page-select option'))
                        .map(option => option.value);
                    const mobile = Array.from(document.querySelectorAll('#mobile-single-page-select option'))
                        .map(option => option.value);
                    return (values.length ? values : mobile).join(',');
                })()
            """.trimIndent())
            val value = JSONTokener(raw).nextValue() as? String
            if (value.isNullOrBlank()) null else value.split(',').mapNotNull { it.toIntOrNull() }
                .takeIf { it.isNotEmpty() && it.size <= 5000 && it == (1..it.size).toList() }
        }
        if (fresh(pageCounts, comicId) == null) pageCounts.put(comicId, Cached(numbers, SystemClock.elapsedRealtime()))
        AtoonRepository.get(Injekt.get<Application>()).rememberPageCount(comicId, numbers.size)
        AtoonDiagnostics.add("Reader page list: ${numbers.size}; work: $comicId")
        return numbers
    }

    suspend fun queryPageCount(comicId: String): Int = pageNumbers(comicId, metadataOnly = true).size

    suspend fun pagesFromId(comicId: String): List<Page> {
        val reader = readerUrl(comicId)
        return pageNumbers(comicId).map { number ->
            Page(number - 1, reader.newBuilder().fragment(number.toString()).build().toString())
        }
    }

    suspend fun imageUrl(page: Page, force: Boolean = false): String {
        val expected = checkNotNull(page.url.toHttpUrlOrNull())
        require(expected.isHttps && readerPath.matches(expected.encodedPath))
        require(expected.fragment?.toIntOrNull() == page.index + 1)
        val key = expected.toString()
        if (!force) fresh(imageUrls, key)?.let { return it }
        return render(expected, "image page ${page.number}", force) { webView ->
            val raw = evaluate(webView, """
                (() => {
                    const number = Number(location.hash.slice(1));
                    const desktop = document.querySelector('#single-page-select');
                    const mobile = document.querySelector('#mobile-single-page-select');
                    const containers = [document.querySelector('#comicImages'), document.querySelector('#mobileImages')];
                    const visible = element => {
                        if (!element || element.closest('.hidden')) return false;
                        const style = getComputedStyle(element);
                        const rect = element.getBoundingClientRect();
                        return style.visibility !== 'hidden' && style.display !== 'none' && rect.width > 0 && rect.height > 0;
                    };
                    const urls = [];
                    for (let i = 0; i < containers.length; i++) {
                        const root = containers[i];
                        if (!visible(root)) continue;
                        const select = i === 0 ? desktop : mobile;
                        if (select && select.options.length && Number(select.value) !== number) continue;
                        for (const img of root.querySelectorAll('picture img, img.lillie')) {
                            if (!visible(img) || !img.complete || img.naturalWidth <= 0 || img.naturalHeight <= 0) continue;
                            const url = img.currentSrc || img.src;
                            if (url && url.startsWith('https:')) urls.push(url);
                        }
                    }
                    const unique = [...new Set(urls)];
                    return unique.length === 1 ? unique[0] : null;
                })()
            """.trimIndent())
            (JSONTokener(raw).nextValue() as? String)?.toHttpUrlOrNull()?.takeIf { it.isHttps }?.toString()
        }.also {
            imageUrls.put(key, Cached(it, SystemClock.elapsedRealtime()))
            AtoonDiagnostics.add("Reader image resolved: page ${page.number}; host=${it.toHttpUrlOrNull()?.host}; format=${it.substringBefore('?').substringAfterLast('.')}")
        }
    }

    private suspend fun <T : Any> render(
        expected: HttpUrl,
        stage: String,
        force: Boolean = false,
        metadataOnly: Boolean = false,
        extract: suspend (WebView) -> T?,
    ): T = renderLock.withLock {
        withContext(Dispatchers.Main) {
            handler.removeCallbacks(idleRelease)
            if (force || metadataOnly) releaseView()
            val webView = reusableView ?: WebView(Injekt.get<Application>()).also {
                reusableView = it
                AtoonPerformance.viewOpened()
            }
            var succeeded = false
            try {
                webView.settings.blockNetworkImage = metadataOnly
                webView.settings.loadsImagesAutomatically = !metadataOnly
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

                    override fun onPageFinished(view: WebView, url: String) {
                        AtoonDiagnostics.add("Reader WebView finished: $stage; $url")
                    }
                }
                AtoonDiagnostics.add("Reader WebView load: $stage; $expected")
                if (webView.url != expected.toString()) webView.loadUrl(expected.toString())
                var previous: T? = null
                var stable = 0
                val result = withTimeoutOrNull(if (metadataOnly) 8_000L else 30_000L) {
                    while (true) {
                        delay(200)
                        check(failure == null) { "Reader 조회 실패: $failure" }
                        val current = webView.url?.toHttpUrlOrNull() ?: continue
                        if (!sameOrigin(current, expected) || current.encodedPath != expected.encodedPath ||
                            current.fragment != expected.fragment
                        ) continue
                        val candidate = extract(webView)
                        if (candidate != null && candidate == previous) stable++ else stable = 0
                        previous = candidate
                        if (candidate != null && stable >= 2) return@withTimeoutOrNull candidate
                    }
                    @Suppress("UNREACHABLE_CODE")
                    error("Reader unavailable")
                }
                val resolved = checkNotNull(result) {
                    AtoonDiagnostics.add("Reader timeout: $stage; current=${webView.url}")
                    "Reader 조회 시간 초과: $stage"
                }
                succeeded = true
                resolved
            } finally {
                if (succeeded && !metadataOnly) handler.postDelayed(idleRelease, 15_000L)
                else releaseView()
            }
        }
    }

    fun invalidateImage(page: Page) {
        imageUrls.remove(page.url)
    }

    private suspend fun evaluate(webView: WebView, script: String): String =
        suspendCancellableCoroutine { continuation ->
            webView.evaluateJavascript(script) { value ->
                if (continuation.isActive) continuation.resume(value ?: "null")
            }
        }
}
